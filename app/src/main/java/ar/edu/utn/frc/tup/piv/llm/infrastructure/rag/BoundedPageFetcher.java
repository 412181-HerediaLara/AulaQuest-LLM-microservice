package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Hace una sola petición GET sin seguir redirects y lee el cuerpo de un 200
 * acotado en bytes y en tiempo TOTAL: si el origen "gotea" bytes, un vigilante
 * cierra el stream al vencer el plazo. */
final class BoundedPageFetcher {

  /** Logger del fetcher. */
  private static final Logger LOG = LoggerFactory.getLogger(BoundedPageFetcher.class);

  /** Status de éxito cuyo cuerpo se lee. */
  private static final int HTTP_OK = 200;

  /** Status de un destino malformado (error permanente). */
  private static final int HTTP_BAD_REQUEST = 400;

  /** User-Agent usado en la petición externa. */
  private static final String USER_AGENT = "llm-service-rag/1.0";

  /** Planificador compartido de los cortes por tiempo (hilo demonio). */
  private static final ScheduledThreadPoolExecutor DEADLINES = newDeadlineScheduler();

  /** Timeout de conexión y de cada petición, en milisegundos. */
  private final int timeoutMs;

  /** Tope de bytes del cuerpo. */
  private final int maxBodyBytes;

  /** Cliente HTTP que no sigue redirects. */
  private final HttpClient http;

  /** Respuesta de un salto.
   * @param status status HTTP
   * @param location cabecera Location, o {@code null}
   * @param contentType cabecera Content-Type, o {@code null}
   * @param body cuerpo acotado (solo en un 200), o {@code null} */
  record Page(int status, String location, String contentType, byte[] body) { }

  /** @param timeoutMsParam timeout de red en milisegundos
   * @param maxBodyBytesParam tope de bytes del cuerpo */
  BoundedPageFetcher(int timeoutMsParam, int maxBodyBytesParam) {
    this.timeoutMs = timeoutMsParam;
    this.maxBodyBytes = maxBodyBytesParam;
    this.http =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofMillis(timeoutMsParam))
            .build();
  }

  /** @param url destino ya validado
   * @param deadlineNanos instante límite de la descarga
   * @return la respuesta del origen
   * @throws HtmlExtractionException con status 0 ante fallo de red o plazo vencido */
  Page get(String url, long deadlineNanos) {
    HttpRequest request;
    try {
      request =
          HttpRequest.newBuilder(URI.create(url))
              .header("User-Agent", USER_AGENT)
              .timeout(Duration.ofNanos(Math.min(TimeUnit.MILLISECONDS.toNanos(timeoutMs),
                  remainingNanos(url, deadlineNanos))))
              .GET()
              .build();
    } catch (IllegalArgumentException malformed) {
      throw new HtmlExtractionException(url, HTTP_BAD_REQUEST, malformed);
    }
    HttpResponse<InputStream> response = send(url, request);
    ScheduledFuture<?> cutoff = armCutoff(response, Math.max(0, deadlineNanos - System.nanoTime()));
    try (InputStream stream = response.body()) {
      int status = response.statusCode();
      String location = response.headers().firstValue("Location").orElse(null);
      String contentType = response.headers().firstValue("Content-Type").orElse(null);
      byte[] body = status == HTTP_OK ? readBounded(stream) : null;
      remainingNanos(url, deadlineNanos);
      return new Page(status, location, contentType, body);
    } catch (IOException readFailure) {
      throw new HtmlExtractionException(url, 0, readFailure);
    } finally {
      cutoff.cancel(false);
    }
  }

  private long remainingNanos(String url, long deadlineNanos) {
    long remaining = deadlineNanos - System.nanoTime();
    if (remaining <= 0) {
      throw new HtmlExtractionException(
          url, 0, new IllegalStateException("Se agotó el tiempo total de descarga"));
    }
    return remaining;
  }

  private HttpResponse<InputStream> send(String url, HttpRequest request) {
    try {
      return http.send(request, HttpResponse.BodyHandlers.ofInputStream());
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new HtmlExtractionException(url, 0, interrupted);
    } catch (IOException networkFailure) {
      // Timeout, DNS o conexión rechazada: status 0 = transitorio.
      throw new HtmlExtractionException(url, 0, networkFailure);
    }
  }

  /** @param stream cuerpo crudo
   * @return hasta {@code maxBodyBytes}; un cuerpo mayor se trunca con aviso
   * @throws IOException si la lectura falla o el vigilante cerró el stream */
  private byte[] readBounded(InputStream stream) throws IOException {
    byte[] read = stream.readNBytes(maxBodyBytes + 1);
    if (read.length > maxBodyBytes) {
      LOG.warn("Ingesta RAG: el cuerpo de la página superó el tope y se truncó [maxBytes={}]",
          maxBodyBytes);
      return Arrays.copyOf(read, maxBodyBytes);
    }
    return read;
  }

  private static ScheduledFuture<?> armCutoff(
      HttpResponse<InputStream> response, long budgetNanos) {
    return DEADLINES.schedule(() -> {
      try {
        response.body().close();
      } catch (IOException closeFailure) {
        LOG.debug("No se pudo cerrar la descarga vencida [{}]",
            closeFailure.getClass().getSimpleName());
      }
    }, budgetNanos, TimeUnit.NANOSECONDS);
  }

  private static ScheduledThreadPoolExecutor newDeadlineScheduler() {
    ScheduledThreadPoolExecutor scheduler =
        new ScheduledThreadPoolExecutor(1, task -> {
          Thread thread = new Thread(task, "rag-html-deadline");
          thread.setDaemon(true);
          return thread;
        });
    scheduler.setRemoveOnCancelPolicy(true);
    return scheduler;
  }
}
