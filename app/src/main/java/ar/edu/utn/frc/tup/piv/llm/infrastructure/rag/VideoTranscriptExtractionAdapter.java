package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Adaptador de {@link VideoTranscriptPort} (HU 4477, T4485): descarga la página
 * del video y su pista de subtítulos por HTTP; {@link VideoCaptionParser} hace
 * la interpretación. Un 4xx del origen se traduce a error permanente (CA4).
 *
 * <p>Ambas descargas validan el destino con {@link OutboundUrlGuard}: la URL la
 * elige el docente y la pista sale del HTML de esa página, así que ninguna de las
 * dos es confiable. Los redirects se siguen a mano para revalidar cada salto. */
@Component
public class VideoTranscriptExtractionAdapter implements VideoTranscriptPort {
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

  /** @param timeoutMsParam timeout de red en milisegundos
   * @param parserParam intérprete de subtítulos */
  @Autowired
  public VideoTranscriptExtractionAdapter(
      @Value("${llm.rag.extraction-timeout-ms:10000}") int timeoutMsParam,
      VideoCaptionParser parserParam) {
    this(timeoutMsParam, parserParam, OutboundUrlGuard.DestinationPolicy.PUBLIC_ONLY);
  }

  /** Visible para tests: el servidor de pruebas escucha en loopback.
   * @param timeoutMsParam timeout de red en milisegundos
   * @param parserParam intérprete de subtítulos
   * @param destinationPolicyParam destinos admitidos */
  VideoTranscriptExtractionAdapter(
      int timeoutMsParam,
      VideoCaptionParser parserParam,
      OutboundUrlGuard.DestinationPolicy destinationPolicyParam) {
    this.client = RestClient.builder().requestFactory(withoutRedirects(timeoutMsParam)).build();
    this.parser = parserParam;
    this.destinationPolicy = destinationPolicyParam;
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

  /** Descarga una URL, traduciendo un 4xx del origen a error permanente; un 5xx
   * o un fallo de red se propaga para que el clasificador lo reintente.
   *
   * <p>Los redirects se recorren a mano y cada salto vuelve a validarse, de modo
   * que un {@code Location} hacia loopback o una red privada se rechaza antes de
   * emitir esa petición.
   *
   * @param url URL a descargar
   * @return el cuerpo de la respuesta */
  private String fetch(String url) {
    String current = url;
    for (int hop = 0; hop <= OutboundUrlGuard.MAX_REDIRECTS; hop++) {
      requirePublicUrl(current);
      ResponseEntity<String> response = requestOnce(current);
      if (!OutboundUrlGuard.isRedirect(response.getStatusCode().value())) {
        String body = response.getBody();
        return body == null ? "" : body;
      }
      current = nextHop(current, response);
    }
    throw new TranscriptNotFoundException(
        url, new IllegalStateException("Se superó el máximo de redirects"));
  }

  /** Emite una sola petición, sin seguir redirects.
   * @param url destino ya validado
   * @return la respuesta cruda del origen */
  private ResponseEntity<String> requestOnce(String url) {
    try {
      return client.get().uri(url).accept(MediaType.ALL).retrieve().toEntity(String.class);
    } catch (RestClientResponseException responseFailure) {
      if (responseFailure.getStatusCode().is4xxClientError()) {
        throw new TranscriptNotFoundException(url, responseFailure);
      }
      throw responseFailure;
    }
  }

  /** @param current URL que originó el 3xx
   * @param response respuesta de redirección
   * @return URL del siguiente salto, aún sin validar */
  private String nextHop(String current, ResponseEntity<String> response) {
    String location = response.getHeaders().getFirst(LOCATION_HEADER);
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
    HttpClient noRedirects =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofMillis(timeoutMsParam))
            .build();
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(noRedirects);
    factory.setReadTimeout(Duration.ofMillis(timeoutMsParam));
    return factory;
  }

  /** @param trackUrl URL base de la pista
   * @return la URL con el parámetro de formato json3 */
  private String withJson3(String trackUrl) {
    return trackUrl + (trackUrl.contains("?") ? "&" : "?") + JSON3_FORMAT;
  }
}