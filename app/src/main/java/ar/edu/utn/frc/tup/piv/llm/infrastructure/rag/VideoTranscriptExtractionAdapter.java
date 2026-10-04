package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Adaptador de {@link VideoTranscriptPort}: descarga la página del video y su
 * pista de subtítulos; {@link VideoCaptionParser} la interpreta. Cada descarga
 * valida el destino con {@link OutboundUrlGuard} y sigue los redirects a mano. */
@Component
public class VideoTranscriptExtractionAdapter implements VideoTranscriptPort {
  /** Registro de las descargas y sus fallos. */
  private static final Logger LOG = LoggerFactory.getLogger(VideoTranscriptExtractionAdapter.class);

  /** Formato de descarga que expone la pista como eventos JSON. */
  private static final String JSON3_FORMAT = "fmt=json3";

  /** Header con la location del siguiente salto. */
  private static final String LOCATION_HEADER = "Location";

  /** Cliente HTTP hacia el proveedor de video. */
  private final RestClient client;

  /** Interpreta el JSON de la página y del track. */
  private final VideoCaptionParser parser;

  /** Destinos admitidos al descargar. En producción siempre pública. */
  private final OutboundUrlGuard.DestinationPolicy destinationPolicy;

  /** Tope de bytes aceptado para el cuerpo descargado (evita OOM). */
  private final int maxBodyBytes;

  /** @param timeoutMsParam timeout de red en milisegundos
   * @param maxBodyBytesParam tope de bytes del cuerpo descargado
   * @param parserParam intérprete de subtítulos */
  @Autowired
  public VideoTranscriptExtractionAdapter(
      @Value("${llm.rag.extraction-timeout-ms:10000}") int timeoutMsParam,
      @Value("${llm.rag.max-upload-bytes:26214400}") int maxBodyBytesParam,
      VideoCaptionParser parserParam) {
    this(
        timeoutMsParam,
        maxBodyBytesParam,
        parserParam,
        OutboundUrlGuard.DestinationPolicy.PUBLIC_ONLY);
  }

  /** Visible para tests: el servidor de pruebas escucha en loopback.
   * @param timeoutMsParam timeout de red en milisegundos
   * @param maxBodyBytesParam tope de bytes del cuerpo descargado
   * @param parserParam intérprete de subtítulos
   * @param destinationPolicyParam destinos admitidos */
  VideoTranscriptExtractionAdapter(
      int timeoutMsParam,
      int maxBodyBytesParam,
      VideoCaptionParser parserParam,
      OutboundUrlGuard.DestinationPolicy destinationPolicyParam) {
    this.client = RestClient.builder().requestFactory(withoutRedirects(timeoutMsParam)).build();
    this.parser = parserParam;
    this.destinationPolicy = destinationPolicyParam;
    this.maxBodyBytes = maxBodyBytesParam;
  }

  /** @param url URL del video
   * @return la transcripción concatenada y limpia
   * @throws TranscriptNotFoundException si el video no expone subtítulos */
  @Override
  public String extractTranscript(String url) {
    String page = fetch(url);
    String trackUrl = parser.selectTrackUrl(page, url);
    String transcript = parser.decodeCaptionTrack(fetch(withJson3(trackUrl)), url);
    if (transcript.isBlank()) {
      throw new TranscriptNotFoundException(url);
    }
    return transcript;
  }

  /** Descarga una URL: un 4xx es permanente y un 5xx o fallo de red se
   * reintenta. Cada salto de redirect se revalida antes de emitirse.
   *
   * @param url URL a descargar
   * @return el cuerpo de la respuesta */
  private String fetch(String url) {
    String current = url;
    for (int hop = 0; hop <= OutboundUrlGuard.MAX_REDIRECTS; hop++) {
      requirePublicUrl(current);
      RawResponse response = requestOnce(current);
      if (!OutboundUrlGuard.isRedirect(response.status().value())) {
        return readBounded(current, response);
      }
      // El cuerpo se cierra antes de resolver el salto: un Location ausente o
      // inválido ya no puede dejar la conexión del 3xx tomada del pool.
      closeUnreadBody(current, response);
      current = nextHop(current, response);
    }
    throw new TranscriptNotFoundException(
        url, new IllegalStateException("Se superó el máximo de redirects"));
  }

  /** Cierra un cuerpo que no llega a leerse (3xx o error) para no dejar la
   * conexión tomada del pool.
   *
   * @param url destino al que corresponde el cuerpo, solo para el diagnóstico
   * @param response respuesta inspeccionada */
  private void closeUnreadBody(String url, RawResponse response) {
    try {
      response.body().close();
    } catch (IOException closeFailure) {
      // El 3xx ya se resolvió con el header Location y el error ya se tradujo a
      // excepción, así que un cierre fallido no invalida la decisión: solo queda
      // por recuperarse del pool antes.
      LOG.debug("No se pudo cerrar el cuerpo no leído de {}", url, closeFailure);
    }
  }

  /** Lee el cuerpo acotado al tope, sobre el stream crudo.
   * @param url destino ya validado
   * @param response respuesta del origen
   * @return el cuerpo como texto UTF-8
   * @throws TranscriptNotFoundException si no se lee o supera el tope */
  private String readBounded(String url, RawResponse response) {
    try (InputStream stream = response.body()) {
      byte[] read = stream.readNBytes(maxBodyBytes + 1);
      if (read.length > maxBodyBytes) {
        throw new TranscriptNotFoundException(
            url, new IllegalStateException("La transcripción supera el tamaño máximo permitido"));
      }
      return new String(read, StandardCharsets.UTF_8);
    } catch (IOException readFailure) {
      throw new TranscriptNotFoundException(url, readFailure);
    }
  }

  /** Traduce una respuesta de error al fallo que espera el worker: un 4xx es
   * permanente y un 5xx se reintenta. El cuerpo del error no se lee.
   *
   * @param url destino ya validado
   * @param response respuesta 4xx/5xx
   * @return la excepción a propagar */
  private RuntimeException asHttpFailure(String url, RawResponse response) {
    closeUnreadBody(url, response);
    RestClientResponseException failure =
        new RestClientResponseException(
            url,
            response.status().value(),
            response.status().toString(),
            new HttpHeaders(response.headers()),
            null,
            StandardCharsets.UTF_8);
    return response.status().is4xxClientError()
        ? new TranscriptNotFoundException(url, failure)
        : failure;
  }

  /** Emite una sola petición, sin seguir redirects y con el cuerpo abierto.
   *
   * @param url destino ya validado
   * @return la respuesta cruda del origen
   * @throws TranscriptNotFoundException si el origen responde 4xx
   * @throws RestClientResponseException si responde 5xx, para que se reintente */
  private RawResponse requestOnce(String url) {
    RawResponse response =
        client
            .get()
            .uri(url)
            .accept(MediaType.ALL)
            .exchange(
                (request, raw) ->
                    new RawResponse(raw.getStatusCode(), raw.getHeaders(), raw.getBody()),
                false);
    if (response.status().isError()) {
      throw asHttpFailure(url, response);
    }
    return response;
  }

  /** @param current URL que originó el 3xx
   * @param response respuesta de redirección
   * @return URL del siguiente salto, aún sin validar */
  private String nextHop(String current, RawResponse response) {
    String location = response.headers().getFirst(LOCATION_HEADER);
    if (location == null || location.isBlank()) {
      throw new TranscriptNotFoundException(
          current, new IllegalStateException("Redirección sin Location"));
    }
    try {
      return OutboundUrlGuard.resolveNextHop(current, location);
    } catch (IllegalArgumentException rejectedLocation) {
      throw new TranscriptNotFoundException(current, rejectedLocation);
    }
  }

  /** @param url destino a validar
   * @return la URL normalizada
   * @throws TranscriptNotFoundException si el destino no es una URL pública; es
   *     permanente, así que el job va directo a la Dead-Letter Queue */
  private String requirePublicUrl(String url) {
    try {
      return OutboundUrlGuard.requirePublicHttpUrl(url, destinationPolicy).toString();
    } catch (IllegalArgumentException rejectedUrl) {
      throw new TranscriptNotFoundException(url, rejectedUrl);
    }
  }

  /** @param timeoutMsParam timeout de red en milisegundos
   * @return request factory que no sigue redirects y aplica timeout */
  private static ClientHttpRequestFactory withoutRedirects(int timeoutMsParam) {
    JdkClientHttpRequestFactory factory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofMillis(timeoutMsParam))
                .build());
    factory.setReadTimeout(Duration.ofMillis(timeoutMsParam));
    return factory;
  }

  /** @param trackUrl URL base de la pista
   * @return la URL con el parámetro de formato json3 */
  private String withJson3(String trackUrl) {
    return trackUrl + (trackUrl.contains("?") ? "&" : "?") + JSON3_FORMAT;
  }

  /** Respuesta cruda del origen, con el cuerpo abierto como stream.
   *
   * @param status código HTTP devuelto por el origen
   * @param headers cabeceras de la respuesta
   * @param body cuerpo abierto, que el consumidor debe cerrar */
  private record RawResponse(
      HttpStatusCode status,
      MultiValueMap<String, String> headers,
      InputStream body) {
  }
}
