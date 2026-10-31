package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptBlockedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TransientHttpStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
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

  /** Redirects que se siguen al releer la API key del watch. YouTube manda
   * {@code www} a {@code m.youtube.com} con el cliente móvil. */
  private static final int DEFAULT_MAX_REDIRECTS = 2;

  /** Motivo de un fallo por key de innertube rechazada. */
  private static final String REASON_KEY_REJECTED = "api key de innertube rechazada";

  /** Motivo de un fallo por video bloqueado por el proveedor. */
  private static final String REASON_VIDEO_BLOCKED = "video bloqueado por el proveedor";

  /** User-Agent del cliente móvil ANDROID de YouTube. */
  private static final String ANDROID_UA =
      "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip";

  /** Nombre del cliente innertube que expone los captions sin PO Token. */
  private static final String CLIENT_NAME = "ANDROID";

  /** Key pública de innertube embebida en la página watch, para el fallback. */
  private static final Pattern WATCH_API_KEY = Pattern.compile("\"INNERTUBE_API_KEY\":\"([^\"]+)\"");

  /** Horas de vida de la key cacheada antes de volver a leerla del watch. */
  private static final int API_KEY_CACHE_TTL_HOURS = 6;

  /** Vida de la key cacheada, en milisegundos. */
  private static final long API_KEY_CACHE_TTL_MILLIS =
      Duration.ofHours(API_KEY_CACHE_TTL_HOURS).toMillis();

  /** Status que indica una key de innertube rechazada. */
  private static final int HTTP_UNAUTHORIZED = 401;

  /** Status que indica una key de innertube rechazada. */
  private static final int HTTP_FORBIDDEN = 403;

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

  /** Descarga la página watch siguiendo sus redirects. */
  private final WatchPageFetcher watchFetcher;

  /** Key leída del watch, cacheada para no repetir la petición por cada job. */
  private volatile String cachedApiKey;

  /** Vencimiento de {@link #cachedApiKey} en milisegundos epoch. */
  private volatile long cachedApiKeyExpiresAt;

  /** @param mapperParam decoder del player response
   * @param baseUrlParam base del proveedor (por defecto YouTube)
   * @param apiKeyParam clave de innertube, o vacío
   * @param clientVersionParam versión del cliente ANDROID
   * @param timeoutMsParam timeout de red en milisegundos
   * @param maxRedirectsParam redirects máximos al releer la key del watch */
  @Autowired
  public YouTubeInnertubeClient(
      ObjectMapper mapperParam,
      @Value("${llm.rag.video.innertube-base-url:https://www.youtube.com}") String baseUrlParam,
      @Value("${llm.rag.video.innertube-api-key:}") String apiKeyParam,
      @Value("${llm.rag.video.client-version:20.10.38}") String clientVersionParam,
      @Value("${llm.rag.video.player-timeout-ms:10000}") int timeoutMsParam,
      @Value("${llm.rag.video.max-redirects:2}") int maxRedirectsParam) {
    this(
        mapperParam,
        baseUrlParam,
        apiKeyParam,
        clientVersionParam,
        timeoutMsParam,
        maxRedirectsParam,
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
    this(
        mapperParam,
        baseUrlParam,
        apiKeyParam,
        clientVersionParam,
        timeoutMsParam,
        DEFAULT_MAX_REDIRECTS,
        destinationPolicyParam);
  }

  YouTubeInnertubeClient(
      ObjectMapper mapperParam,
      String baseUrlParam,
      String apiKeyParam,
      String clientVersionParam,
      int timeoutMsParam,
      int maxRedirectsParam,
      OutboundUrlGuard.DestinationPolicy destinationPolicyParam) {
    this.mapper = mapperParam;
    this.baseUrl = baseUrlParam;
    this.apiKey = apiKeyParam;
    this.clientVersion = clientVersionParam;
    this.destinationPolicy = destinationPolicyParam;
    this.client = RestClient.builder().requestFactory(noRedirects(timeoutMsParam)).build();
    this.watchFetcher = new WatchPageFetcher(this.client, maxRedirectsParam, destinationPolicyParam);
  }

  /** @param videoId id de 11 caracteres
   * @param language idioma preferido ISO 639-1, o {@code null}
   * @return el arreglo {@code captionTracks} del player
   * @throws TranscriptNotFoundException si el video no está disponible
   * @throws TranscriptBlockedException si el proveedor limita o bloquea */
  public JsonNode fetchCaptionTracks(String videoId, String language) {
    // Sin key no se aborta: el player también responde sin ella. Solo un fallo
    // del player se clasifica (RF2/RF3).
    YouTubePlayerResponse response = player(videoId, language, firstKey(videoId).orElse(null));
    if (response.keyRejected()) {
      // La key configurada/cacheada puede haber rotado: se invalida y se relee
      // del watch sin caché antes de reintentar.
      invalidateApiKey();
      String watchKey = apiKeyFromWatch(videoId, true);
      if (watchKey != null && !watchKey.isBlank()) {
        response = player(videoId, language, watchKey);
      }
    }
    if (response.keyRejected()) {
      // La key está mal o rotó: problema de plataforma, no del video. Se
      // clasifica transitorio para reintentar en vez de quedar INVALID_FILE.
      throw new TranscriptBlockedException(REASON_KEY_REJECTED);
    }
    return switch (response.playability()) {
      case OK -> {
        if (response.tracks().isEmpty()) {
          throw new TranscriptNotFoundException("video " + videoId);
        }
        yield response.tracks();
      }
      case BLOCKED -> throw new TranscriptBlockedException(REASON_VIDEO_BLOCKED);
      case UNAVAILABLE -> throw new TranscriptNotFoundException("video " + videoId);
    };
  }

  /** @param videoId id del video
   * @return la clave configurada o la leída del watch; vacío si no hay ninguna */
  private Optional<String> firstKey(String videoId) {
    if (apiKey != null && !apiKey.isBlank()) {
      return Optional.of(apiKey);
    }
    return Optional.ofNullable(apiKeyFromWatch(videoId, false)).filter(key -> !key.isBlank());
  }

  /** @param videoId id del video
   * @param language idioma preferido
   * @param key clave de innertube a usar
   * @return el resultado del player
   * @throws TranscriptBlockedException si limita (429/5xx) o la red falla */
  private YouTubePlayerResponse player(String videoId, String language, String key) {
    try {
      UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(baseUrl).path(PLAYER_PATH);
      if (key != null && !key.isBlank()) {
        builder.queryParam("key", key);
      }
      String uri = builder.build().toUriString();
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
      return YouTubePlayerResponse.parse(body, mapper);
    } catch (RestClientResponseException httpFailure) {
      if (TransientHttpStatus.isTransient(httpFailure.getStatusCode().value())) {
        throw new TranscriptBlockedException(
            "player " + httpFailure.getStatusCode().value(), httpFailure);
      }
      int status = httpFailure.getStatusCode().value();
      if (status == HTTP_UNAUTHORIZED || status == HTTP_FORBIDDEN) {
        return YouTubePlayerResponse.apiKeyRejected();
      }
      // 400/404/etc.: el pedido o el video no se arreglan reintentando.
      throw new TranscriptNotFoundException("player " + status, httpFailure);
    } catch (ResourceAccessException networkFailure) {
      throw new TranscriptBlockedException("player inaccesible", networkFailure);
    }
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

  /** Lee la API key de la página watch siguiendo sus redirects (YouTube manda
   * {@code www} a {@code m.youtube.com} con el cliente móvil).
   * @param videoId id del video
   * @param forceRefresh si {@code true}, ignora la caché y la actualiza
   * @return la API key de la página watch, o {@code null} si no hay ninguna */
  private String apiKeyFromWatch(String videoId, boolean forceRefresh) {
    if (!forceRefresh) {
      String cached = cachedApiKey;
      if (cached != null && System.currentTimeMillis() < cachedApiKeyExpiresAt) {
        return cached;
      }
    }
    try {
      String startUrl =
          UriComponentsBuilder.fromUriString(baseUrl).path(WATCH_PATH + videoId).build().toUriString();
      // El GET /watch con UA móvil responde 302 a m.youtube.com; el fetcher
      // sigue
      // el redirect a mano validando cada destino con el guard de SSRF. Sin
      // key,
      // el llamador igual invoca el player (RF2).
      return cacheKeyFrom(watchFetcher.fetch(startUrl, ANDROID_UA));
    } catch (Exception watchFailure) {
      LOG.debug("No se pudo releer la API key de innertube del watch", watchFailure);
      return null;
    }
  }

  /** @param page cuerpo de la página watch ya resuelta
   * @return la key cacheada, o {@code null} si la página no la trae */
  private String cacheKeyFrom(String page) {
    Matcher matcher = WATCH_API_KEY.matcher(page == null ? "" : page);
    if (matcher.find()) {
      cachedApiKey = matcher.group(1);
      cachedApiKeyExpiresAt = System.currentTimeMillis() + API_KEY_CACHE_TTL_MILLIS;
      return cachedApiKey;
    }
    return null;
  }

  /** Invalida la key cacheada: vence la entrada para forzar la relectura. */
  private void invalidateApiKey() {
    cachedApiKeyExpiresAt = 0L;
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
