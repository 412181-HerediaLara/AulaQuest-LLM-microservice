package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptBlockedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Obtiene las pistas de captions del player innertube de YouTube con el cliente
 * ANDROID, evitando el PO Token que bloquea el scraping de la página {@code watch}
 * (la URL de {@code timedtext} de esa página responde vacío). HU 4477, contrato
 * v1.4.0 ({@code source_type=VIDEO}). */
@Component
public class YouTubeInnertubeClient {

  /** Ruta del endpoint innertube que devuelve el player response. */
  private static final String PLAYER_PATH = "/youtubei/v1/player";

  /** Ruta de la página del video: solo se usa para releer la API key si el player falla. */
  private static final String WATCH_PATH = "/watch?v=";

  /** User-Agent del cliente móvil ANDROID de YouTube. */
  private static final String ANDROID_UA =
      "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip";

  /** Nombre del cliente innertube que expone los captions sin PO Token. */
  private static final String CLIENT_NAME = "ANDROID";

  /** Key pública de innertube embebida en la página watch, para el fallback. */
  private static final Pattern WATCH_API_KEY = Pattern.compile("\"INNERTUBE_API_KEY\":\"([^\"]+)\"");

  /** Clave en el query con la API key público de innertube. */
  private static final String API_KEY_PARAM = "?key=";

  /** Status de límite de solicitudes (se reintenta). */
  private static final int TOO_MANY_REQUESTS = 429;

  /** Primer status de la familia 5xx (se reintenta). */
  private static final int SERVER_ERROR = 500;

  /** Cliente HTTP hacia YouTube. */
  private final RestClient client;

  /** Decoder del player response. */
  private final ObjectMapper mapper;

  /** Base del proveedor; configurable para apuntar a un doble en tests. */
  private final String baseUrl;

  /** Clave de innertube por defecto. */
  private final String apiKey;

  /** Versión del cliente ANDROID. */
  private final String clientVersion;

  /** Destinos admitidos para las peticiones salientes. */
  private final OutboundUrlGuard.DestinationPolicy destinationPolicy;

  /** @param mapperParam decoder del player response
   * @param baseUrlParam base del proveedor (por defecto YouTube)
   * @param apiKeyParam clave de innertube
   * @param clientVersionParam versión del cliente ANDROID
   * @param timeoutMsParam timeout de red en milisegundos */
  @Autowired
  public YouTubeInnertubeClient(
      ObjectMapper mapperParam,
      @Value("${llm.rag.video.innertube-base-url:https://www.youtube.com}") String baseUrlParam,
      @Value("${llm.rag.video.innertube-api-key}") String apiKeyParam,
      @Value("${llm.rag.video.client-version:20.10.38}") String clientVersionParam,
      @Value("${llm.rag.video.player-timeout-ms:10000}") int timeoutMsParam) {
    this(
        mapperParam,
        baseUrlParam,
        apiKeyParam,
        clientVersionParam,
        timeoutMsParam,
        OutboundUrlGuard.DestinationPolicy.PUBLIC_ONLY);
  }

  /** Visible para tests: el servidor de pruebas escucha en loopback.
   * @param mapperParam decoder del player response
   * @param baseUrlParam base del proveedor
   * @param apiKeyParam clave de innertube
   * @param clientVersionParam versión del cliente ANDROID
   * @param timeoutMsParam timeout de red en milisegundos
   * @param destinationPolicyParam destinos admitidos */
  YouTubeInnertubeClient(
      ObjectMapper mapperParam,
      String baseUrlParam,
      String apiKeyParam,
      String clientVersionParam,
      int timeoutMsParam,
      OutboundUrlGuard.DestinationPolicy destinationPolicyParam) {
    this.mapper = mapperParam;
    this.baseUrl = baseUrlParam;
    this.apiKey = apiKeyParam;
    this.clientVersion = clientVersionParam;
    this.destinationPolicy = destinationPolicyParam;
    this.client = RestClient.builder().requestFactory(noRedirects(timeoutMsParam)).build();
  }

  /** @param videoId id de 11 caracteres
   * @param language idioma preferido ISO 639-1, o {@code null}
   * @return el arreglo {@code captionTracks} del player
   * @throws TranscriptNotFoundException si el video no expone captions
   * @throws TranscriptBlockedException si el proveedor limita o no responde */
  public JsonNode fetchCaptionTracks(String videoId, String language) {
    JsonNode tracks = player(videoId, language, apiKey);
    if (tracks == null) {
      // La clave por defecto puede haber quedado obsoleta: releerla del watch y reintentar.
      tracks = player(videoId, language, apiKeyFromWatch(videoId));
    }
    if (tracks == null || tracks.isEmpty()) {
      throw new TranscriptNotFoundException("video " + videoId);
    }
    return tracks;
  }

  /** @param videoId id del video
   * @param language idioma preferido
   * @param key clave de innertube a usar
   * @return el arreglo de pistas, o {@code null} si el player respondió un 4xx
   * @throws TranscriptBlockedException si el proveedor limita o no responde */
  private JsonNode player(String videoId, String language, String key) {
    try {
      String uri = baseUrl + PLAYER_PATH + API_KEY_PARAM + key;
      OutboundUrlGuard.requirePublicHttpUrl(uri, destinationPolicy);
      String body =
          client
              .post()
              .uri(uri)
              .contentType(MediaType.APPLICATION_JSON)
              .accept(MediaType.APPLICATION_JSON)
              .header("User-Agent", ANDROID_UA)
              .headers(headers -> setLanguage(headers, language))
              .body(
                  Map.of(
                      "context",
                      Map.of(
                          "client",
                          Map.of("clientName", CLIENT_NAME, "clientVersion", clientVersion)),
                      "videoId",
                      videoId))
              .retrieve()
              .body(String.class);
      return captionTracksFrom(body);
    } catch (RestClientResponseException httpFailure) {
      if (isTransientStatus(httpFailure.getStatusCode().value())) {
        throw new TranscriptBlockedException(
            "player " + httpFailure.getStatusCode().value(), httpFailure);
      }
      return null;
    } catch (TranscriptBlockedException blocked) {
      throw blocked;
    } catch (Exception failure) {
      throw new TranscriptBlockedException("player inaccesible", failure);
    }
  }

  /** @param body player response
   * @return el arreglo {@code captionTracks} si existe, o {@code null} */
  private JsonNode captionTracksFrom(String body) {
    try {
      JsonNode tracks =
          mapper
              .readTree(body)
              .path("captions")
              .path("playerCaptionsTracklistRenderer")
              .path("captionTracks");
      return tracks.isArray() ? tracks : null;
    } catch (Exception parseFailure) {
      return null;
    }
  }

  /** @param videoId id del video
   * @return la API key embebida en la página watch, o la configurada si no se pudo leer */
  private String apiKeyFromWatch(String videoId) {
    try {
      String uri = baseUrl + WATCH_PATH + videoId;
      OutboundUrlGuard.requirePublicHttpUrl(uri, destinationPolicy);
      String page =
          client
              .get()
              .uri(uri)
              .header("User-Agent", ANDROID_UA)
              .accept(MediaType.TEXT_HTML)
              .retrieve()
              .body(String.class);
      Matcher matcher = WATCH_API_KEY.matcher(page == null ? "" : page);
      return matcher.find() ? matcher.group(1) : apiKey;
    } catch (Exception watchFailure) {
      return apiKey;
    }
  }

  /** @param headers headers de la petición
   * @param language idioma preferido, o {@code null} */
  private static void setLanguage(HttpHeaders headers, String language) {
    if (language != null && !language.isBlank()) {
      headers.set("Accept-Language", language);
    }
  }

  /** @param status status HTTP observado
   * @return {@code true} si conviene reintentar (429 o 5xx) */
  private static boolean isTransientStatus(int status) {
    return status == TOO_MANY_REQUESTS || status >= SERVER_ERROR;
  }

  /** @param timeoutMs timeout de red en milisegundos
   * @return request factory que no sigue redirects y aplica timeout */
  private static JdkClientHttpRequestFactory noRedirects(int timeoutMs) {
    JdkClientHttpRequestFactory factory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .build());
    factory.setReadTimeout(Duration.ofMillis(timeoutMs));
    return factory;
  }
}
