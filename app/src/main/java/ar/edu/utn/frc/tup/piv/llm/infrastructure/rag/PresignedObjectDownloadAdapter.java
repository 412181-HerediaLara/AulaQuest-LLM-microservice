package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DownloadedObject;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundAllowlist;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Descarga el material desde la URL prefirmada de solo lectura del
 * almacenamiento compartido (HU #3964 / T17). Hace un GET HTTP directo, sin el
 * token M2M y sin seguir redirects, y solo admite destinos de la allowlist de
 * almacenamiento (T18). La URL prefirmada es un secreto: no se loguea ni viaja
 * en ninguna excepción. */
@Component
public class PresignedObjectDownloadAdapter implements ObjectDownloadPort {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(PresignedObjectDownloadAdapter.class);

  /** Status usado para señalar que el cuerpo superó el tope permitido. */
  private static final int PAYLOAD_TOO_LARGE = 413;

  /** Status de una URL rechazada antes de emitir la petición. */
  private static final int HTTP_BAD_REQUEST = 400;

  /** Primer status de la familia 2xx (respuesta exitosa). */
  private static final int HTTP_OK_MIN = 200;

  /** Primer status fuera de la familia 2xx. */
  private static final int HTTP_OK_MAX = 300;

  /** Tiempo de conexión máximo con el almacenamiento. */
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

  /** Tamaño del bloque de lectura del cuerpo descargado. */
  private static final int READ_CHUNK_BYTES = 8192;

  /** Planificador compartido de los cortes por tiempo: al cancelar una tarea
   * la quita de la cola, así una descarga exitosa no deja nada pendiente. */
  private static final ScheduledThreadPoolExecutor DEADLINES = newDeadlineScheduler();

  /** Cliente HTTP hacia el almacenamiento; no sigue redirects. */
  private final HttpClient http;

  /** Allowlist de hosts del almacenamiento (host o host:puerto). */
  private final List<String> allowedHosts;

  /** Tope de tiempo de la descarga, en milisegundos. */
  private final Duration timeout;

  /** Tope de bytes aceptado para el objeto descargado. */
  private final long maxBytes;

  /** @param allowedHostsParam allowlist de hosts separada por comas
   * @param timeoutMsParam tope de tiempo de la descarga, en milisegundos
   * @param maxBytesParam tope de bytes del objeto, en bytes */
  public PresignedObjectDownloadAdapter(
      @Value("${llm.rag.presigned-download.allowed-hosts:}") String allowedHostsParam,
      @Value("${llm.rag.extraction-timeout-ms:10000}") long timeoutMsParam,
      @Value("${llm.rag.presigned-download.max-bytes:20971520}") long maxBytesParam) {
    this.http =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(CONNECT_TIMEOUT)
            .build();
    this.allowedHosts =
        Arrays.stream(allowedHostsParam.split(",")).map(String::trim).filter(h -> !h.isEmpty())
            .toList();
    if (this.allowedHosts.isEmpty()) {
      LOG.warn(
          "llm.rag.presigned-download.allowed-hosts está vacía: las URLs prefirmadas a un"
              + " almacenamiento interno serán rechazadas por la política de destinos públicos");
    }
    this.timeout = Duration.ofMillis(timeoutMsParam);
    this.maxBytes = maxBytesParam;
  }

  /** @param presignedUrl URL prefirmada de lectura
   * @param traceparent contexto de traza a propagar, o {@code null}
   * @param requestId identificador de correlación a propagar
   * @return los bytes del documento y su SHA-256
   * @throws ObjectDownloadException si el destino no se admite, la descarga
   *     falla o el cuerpo supera el tope */
  @Override
  public DownloadedObject download(String presignedUrl, String traceparent, String requestId) {
    URI uri;
    try {
      uri = OutboundAllowlist.require(presignedUrl, allowedHosts);
    } catch (IllegalArgumentException rejectedUrl) {
      throw new ObjectDownloadException(
          "La URL prefirmada no es un destino admisible", HTTP_BAD_REQUEST, rejectedUrl);
    }
    HttpRequest.Builder request = HttpRequest.newBuilder(uri).timeout(timeout).GET();
    if (requestId != null && !requestId.isBlank()) {
      request.header("X-Request-Id", requestId);
    }
    if (traceparent != null && !traceparent.isBlank()) {
      request.header("traceparent", traceparent);
    }
    HttpResponse<InputStream> response;
    try {
      response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new ObjectDownloadException("La descarga del objeto fue interrumpida", 0, interrupted);
    } catch (IOException networkFailure) {
      throw new ObjectDownloadException(
          "No se pudo contactar el almacenamiento", 0, networkFailure);
    }
    AtomicBoolean timedOut = new AtomicBoolean();
    ScheduledFuture<?> deadline = armDeadline(response, timedOut);
    try (InputStream body = response.body()) {
      if (response.statusCode() < HTTP_OK_MIN || response.statusCode() >= HTTP_OK_MAX) {
        throw new ObjectDownloadException(
            "El almacenamiento rechazó la descarga", response.statusCode());
      }
      // El SHA-256 se acumula bloque a bloque mientras se lee (#7606).
      MessageDigest sha256 = sha256();
      byte[] bytes = readWithinDeadline(new DigestInputStream(body, sha256));
      if (bytes.length == 0) {
        // Un objeto vacío no se arregla reintentando: es un archivo inválido
        // (#7607). Con status 0 se clasificaba como fallo de red y se
        // reintentaba.
        throw new MaterialRejectionException("INVALID_FILE", "El objeto descargado está vacío");
      }
      return new DownloadedObject(bytes, HexFormat.of().formatHex(sha256.digest()));
    } catch (IOException readFailure) {
      if (timedOut.get()) {
        throw new ObjectDownloadException(
            "La descarga del objeto excedió el tiempo máximo", 0, readFailure);
      }
      throw new ObjectDownloadException(
          "No se pudo leer el objeto descargado", 0, readFailure);
    } finally {
      deadline.cancel(false);
    }
  }

  /** Programa el cierre del cuerpo si la lectura no termina a tiempo.
   * @param response respuesta cuyo cuerpo se cierra al vencer el plazo
   * @param timedOut marca que se activa cuando el plazo venció
   * @return la tarea programada, para cancelarla al terminar */
  private ScheduledFuture<?> armDeadline(
      HttpResponse<InputStream> response, AtomicBoolean timedOut) {
    return DEADLINES.schedule(() -> {
      timedOut.set(true);
      try {
        response.body().close();
      } catch (IOException closeFailure) {
        LOG.debug("No se pudo cerrar la descarga vencida [{}]",
            closeFailure.getClass().getSimpleName());
      }
    }, timeout.toMillis(), TimeUnit.MILLISECONDS);
  }

  /** @return el planificador de cortes por tiempo, con hilo demonio */
  private static ScheduledThreadPoolExecutor newDeadlineScheduler() {
    ScheduledThreadPoolExecutor scheduler =
        new ScheduledThreadPoolExecutor(1, task -> {
          Thread thread = new Thread(task, "rag-download-deadline");
          thread.setDaemon(true);
          return thread;
        });
    scheduler.setRemoveOnCancelPolicy(true);
    return scheduler;
  }

  /** @return un digest SHA-256 nuevo */
  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException(missing);
    }
  }

  /** Lee el cuerpo acotando el tamaño y el tiempo TOTAL (el timeout de la
   * petición solo cubre hasta los headers). Nunca reserva más de
   * {@code maxBytes + 1} y corta si el almacenamiento "gotea" bytes lentamente.
   * @param body stream del cuerpo
   * @return los bytes leídos, ya validado el tope
   * @throws IOException si falla la lectura del stream */
  private byte[] readWithinDeadline(InputStream body) throws IOException {
    long deadline = System.nanoTime() + timeout.toNanos();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buffer = new byte[READ_CHUNK_BYTES];
    int read = body.read(buffer);
    while (read != -1) {
      out.write(buffer, 0, read);
      if (out.size() > maxBytes) {
        throw new ObjectDownloadException(
            "El objeto supera el tamaño máximo permitido", PAYLOAD_TOO_LARGE);
      }
      if (System.nanoTime() > deadline) {
        throw new ObjectDownloadException("La descarga del objeto excedió el tiempo máximo", 0);
      }
      read = body.read(buffer);
    }
    return out.toByteArray();
  }
}
