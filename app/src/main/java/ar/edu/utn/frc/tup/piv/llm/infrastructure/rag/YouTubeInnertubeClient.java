package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptBlockedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

/** Obtiene las pistas de captions del player innertube de YouTube con el
 * cliente ANDROID, evitando el PO Token que bloquea el scraping de la página
 * {@code watch} (su {@code timedtext} responde vacío). HU 4477, contrato
 * v1.5.0 ({@code source_type=VIDEO}). */
@Component
public class YouTubeInnertubeClient {

  /** Registro de la relectura de la API key. */
  private static final Logger LOG = LoggerFactory.getLogger(YouTubeInnertubeClient.class);

  /** Ruta del endpoint innertube que devuelve el player response. */
  private static final String PLAYER_PATH = "/youtubei/v1/player";

  /** Ruta de la página del video: se usa para releer la API key. */
  private static final String WATCH_PATH = "/watch?v=";

  /** User-Agent del cliente móvil ANDROID de YouTube. */
  private static final String ANDROID_UA =
      "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip";

  /** Nombre del cliente innertube que expone los captions sin PO Token. */
  private static final String CLIENT_NAME = "ANDROID";

  /** Key pública de innertube embebida en la página watch, para el fallback. */
  private static final Pattern WATCH_API_KEY = Pattern.compile("\"INNERTUBE_API_KEY\":\"([^\"]+)\"");

  /** Estado del player para un video reproducible con normalidad. */
  private static final String PLAYABLE_STATUS = "OK";

  /** Estado que pide confirmar que no es un bot: es transitorio, se reintenta. */
  private static final String LOGIN_REQUIRED_STATUS = "LOGIN_REQUIRED";

  /** Horas de vida de la key cacheada antes de volver a leerla del watch. */
  private static final int API_KEY_CACHE_TTL_HOURS = 6;

  /** Vida de la key cacheada antes de volver a leerla del watch. */
  private static final long API_KEY_CACHE_TTL_MILLIS = Duration.ofHours(API_KEY_CACHE_TTL_HOURS).toMillis();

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

  /** Clave de innertube configurada, o vacío para resolverla del watch. */
  private final String apiKey;

  /** Versión del cliente ANDROID. */
  private final String clientVersion;

  /** Destinos admitidos para las peticiones salientes. */
  private final OutboundUrlGuard.DestinationPolicy destinationPolicy;

  /** Key leída del watch, cacheada para no repetir la petición por cada job. */
  private volatile String cachedApiKey;

  /** Vencimiento de {@link #cachedApiKey} en milisegundos epoch. */
  private volatile long cachedApiKeyExpiresAt;

  /** Reproducibilidad del video según el player. */
  private enum Playability {
    /** Reproducible: el player trae (posiblemente vacío) {@code captionTracks}. */
    OK,
    /** El proveedor pide confirmación ("no sos un bot"): transitorio. */
    BLOCKED,
    /** Video no disponible, eliminado o respuesta ilegible: permanente. */
    UNAVAILABLE
  }

  /** Resultado de una llamada al player.
   * @param tracks pistas de captions; vacío si el player no las expone
   * @param playability reproducibilidad del video
   * @param keyRejected si la clave fue rechazada (reintentar con la del watch) */
  private record PlayerResponse(JsonNode tracks, Playability playability, boolean keyRejected) { }

  /** @param mapperParam decoder del player response
   * @param baseUrlParam base del proveedor (por defecto YouTube)
   * @param apiKeyParam clave de innertube, o vacío
   * @param clientVersionParam versión del cliente ANDROID
   * @param timeoutMsParam timeout de red en milisegundos */
  @Autowired
  public YouTubeInnertubeClient(
      ObjectMapper mapperParam,
      @Value("${llm.rag.video.innertube-base-url:https://www.youtube.com}") String baseUrlParam,
      @Value("${llm.rag.video.innertube-api-key:}") String apiKeyParam,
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

  /** @param mapperParam decoder del player response
   * @param baseUrlParam base del proveedor
   * @param apiKeyParam clave de innertube, o vacío
   * @param clientVersionParam versión del cliente
   * @param timeoutMsParam timeout de red en milisegundos
   * @param destinationPolicyParam destinos admitidos; solo tests */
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
   * @throws TranscriptNotFoundException si el video no está disponible
   * @throws TranscriptBlockedException si el proveedor limita */
  public JsonNode fetchCaptionTracks(String videoId, String language) {
    PlayerResponse response = player(videoId, language, firstKey(videoId));
    if (response.keyRejected()) {
      String watchKey = apiKeyFromWatch(videoId);
      if (watchKey != null && !watchKey.isBlank()) {
        response = player(videoId, language, watchKey);
      }
    }
    if (response.keyRejected()) {
      // Un 4xx que persiste no se arregla reintentando: el request está mal o el
      // video no admite este cliente.
      throw new TranscriptNotFoundException("video " + videoId);
    }
    return switch (response.playability()) {
      case OK -> {
        if (response.tracks().isEmpty()) {
          throw new TranscriptNotFoundException("video " + videoId);
        }
        yield response.tracks();
      }
      case BLOCKED -> throw new TranscriptBlockedException("video bloqueado por el proveedor");
      case UNAVAILABLE -> throw new TranscriptNotFoundException("video " + videoId);
    };
  }

  /** @param videoId id del video
   * @return la clave configurada o la leída del watch
   * @throws TranscriptBlockedException si no hay ninguna clave disponible */
  private String firstKey(String videoId) {
    if (apiKey != null && !apiKey.isBlank()) {
      return apiKey;
    }
    String watchKey = apiKeyFromWatch(videoId);
    if (watchKey == null || watchKey.isBlank()) {
      throw new TranscriptBlockedException("sin api key de innertube");
    }
    return watchKey;
  }

  /** @param videoId id del video
   * @param language idioma preferido
   * @param key clave de innertube a usar
   * @return el resultado del player
   * @throws TranscriptBlockedException si limita (429/5xx) o la red falla */
  private PlayerResponse player(String videoId, String language, String key) {
    try {
      String uri =
          UriComponentsBuilder.fromUriString(baseUrl)
              .path(PLAYER_PATH)
              .queryParam("key", key)
              .build()
              .toUriString();
      OutboundUrlGuard.requirePublicHttpUrl(uri, destinationPolicy);
      String body =
          client
              .post()
              .uri(uri)
              .contentType(MediaType.APPLICATION_JSON)
              .accept(MediaType.APPLICATION_JSON)
              .header("User-Agent", ANDROID_UA)
              .headers(
                  headers -> {
                    if (language != null && !language.isBlank()) {
                      headers.set("Accept-Language", language);
                    }
                  })
              .body(playerRequest(videoId, language))
              .retrieve()
              .body(String.class);
      return parsePlayer(body);
    } catch (RestClientResponseException httpFailure) {
      if (isTransientStatus(httpFailure.getStatusCode().value())) {
        throw new TranscriptBlockedException(
            "player " + httpFailure.getStatusCode().value(), httpFailure);
      }
      return new PlayerResponse(null, Playability.UNAVAILABLE, true);
    } catch (ResourceAccessException networkFailure) {
      throw new TranscriptBlockedException("player inaccesible", networkFailure);
    }
  }

  /** @param body player response
   * @return reproducibilidad y pistas; un cuerpo ilegible es un video no disponible */
  private PlayerResponse parsePlayer(String body) {
    if (body == null || body.isBlank()) {
      return new PlayerResponse(null, Playability.UNAVAILABLE, false);
    }
    JsonNode root;
    try {
      root = mapper.readTree(body);
    } catch (JsonProcessingException nonJson) {
      return new PlayerResponse(null, Playability.UNAVAILABLE, false);
    }
    String status = root == null ? "" : root.path("playabilityStatus").path("status").asText();
    if (LOGIN_REQUIRED_STATUS.equals(status)) {
      return new PlayerResponse(null, Playability.BLOCKED, false);
    }
    if (!PLAYABLE_STATUS.equals(status)) {
      // ERROR, UNPLAYABLE, etc.: el video no está disponible; reintentar no lo arregla.
      return new PlayerResponse(null, Playability.UNAVAILABLE, false);
    }
    JsonNode tracks =
        root.path("captions").path("playerCaptionsTracklistRenderer").path("captionTracks");
    return new PlayerResponse(tracks.isArray() ? tracks : mapper.createArrayNode(), Playability.OK, false);
  }

  /** @param videoId id del video
   * @param language idioma preferido, o {@code null}
   * @return el cuerpo JSON del player, con el idioma en el contexto */
  private Map<String, Object> playerRequest(String videoId, String language) {
    Map<String, Object> clientContext = new HashMap<>();
    clientContext.put("clientName", CLIENT_NAME);
    clientContext.put("clientVersion", clientVersion);
    if (language != null && !language.isBlank()) {
      clientContext.put("hl", language);
    }
    return Map.of("context", Map.of("client", clientContext), "videoId", videoId);
  }

  /** @param videoId id del video
   * @return la API key de la página watch (cacheada), o {@code null} */
  private String apiKeyFromWatch(String videoId) {
    String cached = cachedApiKey;
    if (cached != null && System.currentTimeMillis() < cachedApiKeyExpiresAt) {
      return cached;
    }
    try {
      String uri = UriComponentsBuilder.fromUriString(baseUrl).path(WATCH_PATH + videoId).build().toUriString();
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
      if (matcher.find()) {
        cachedApiKey = matcher.group(1);
        cachedApiKeyExpiresAt = System.currentTimeMillis() + API_KEY_CACHE_TTL_MILLIS;
        return cachedApiKey;
      }
      return null;
    } catch (Exception watchFailure) {
      LOG.debug("No se pudo releer la API key de innertube del watch", watchFailure);
      return null;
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
