package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseServiceTokenProvider;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Proveedor renovable de tokens M2M vía client_credentials ante Users.
 */
@Component
public class ClientCredentialsCourseServiceTokenProvider implements CourseServiceTokenProvider {

  /** Logger del componente. */
  private static final Logger LOGGER = LoggerFactory.getLogger(ClientCredentialsCourseServiceTokenProvider.class);

  /** Margen en segundos antes de la expiracion para renovar (30s). */
  private static final long EXPIRATION_BUFFER_SECONDS = 30L;

  /** Duracion por defecto si expires_in falta (60s). */
  private static final long DEFAULT_EXPIRES_IN_SECONDS = 60L;

  /** Minimo TTL efectivo en segundos. */
  private static final long MIN_EFFECTIVE_TTL_SECONDS = 5L;

  /** Tipo de concesion. */
  private static final String GRANT_TYPE = "client_credentials";

  /** Audiencia por defecto: Cursos. */
  private static final String DEFAULT_AUDIENCE = "course-service";

  /** Scope por defecto, el que hoy exige Cursos para membresía. */
  static final String DEFAULT_SCOPE = "course.enrollment.read";

  /** Límite de conexión y de lectura del pedido de token, como el de ai_enabled. */
  static final Duration TOKEN_TIMEOUT = Duration.ofMillis(1500);

  /** Tras un fallo no se vuelve a pedir token durante este lapso: los hilos que
   * llegan fallan enseguida en vez de hacer fila de 1,5 s cada uno. */
  static final Duration FAILURE_BACKOFF = Duration.ofSeconds(10);

  /** Motivo del 503 cuando no se obtiene token. */
  private static final String TOKEN_ERROR = "Error de emisión de token M2M";
  /** Dependencia que emite el token, para {@code params.dependency}. */
  private static final String IDENTITY = "identity";

  /** Cliente HTTP hacia Users. */
  private final RestClient restClient;

  /** Ruta del endpoint de tokens. */
  private final String tokenUri;

  /** Client ID. */
  private final String configuredClientId;

  /** Client secret. */
  private final String configuredClientSecret;

  /** Scope solicitado en cada emisión de token. */
  private final String scope;

  /** Audiencia solicitada en cada emisión de token. */
  private final String audience;

  /** Reloj para vigencia. */
  private final Clock currentClock;

  /** Monitor de sincronizacion. */
  private final Object lock = new Object();

  /** Token M2M en memoria. */
  private volatile String cachedToken;

  /** Instante de expiracion. */
  private volatile Instant expiresAt = Instant.EPOCH;

  /** Antes de este instante no se pide token: el último pedido falló. */
  private volatile Instant retryNotBefore = Instant.EPOCH;

  /**
   * @param restClientBuilder builder de cliente HTTP
   * @param gatewayBaseUrl URL base del Gateway
   * @param tokenPath ruta de emision de tokens
   * @param clientIdParam id de cliente
   * @param clientSecretParam secreto de cliente
   * @param scopeParam scope a solicitar
   */
  @Autowired
  public ClientCredentialsCourseServiceTokenProvider(
      RestClient.Builder restClientBuilder,
      @Value("${llm.users.base-url:http://api-gateway:8080}") String gatewayBaseUrl,
      @Value("${llm.courses.token-uri:/api/users/public/auth/token}") String tokenPath,
      @Value("${app.client-id:llm-service}") String clientIdParam,
      @Value("${app.client-secret:}") String clientSecretParam,
      @Value("${llm.courses.token-scope:" + DEFAULT_SCOPE + "}") String scopeParam) {
    this(
        tokenClient(restClientBuilder, gatewayBaseUrl),
        tokenPath,
        clientIdParam,
        clientSecretParam,
        new Target(scopeParam, DEFAULT_AUDIENCE),
        Clock.systemUTC());
  }

  /**
   * Crea el proveedor con el scope por defecto.
   * @param restClientBuilder builder de cliente HTTP
   * @param gatewayBaseUrl URL base del Gateway
   * @param tokenPath ruta de emision de tokens
   * @param clientIdParam id de cliente
   * @param clientSecretParam secreto de cliente
   */
  public ClientCredentialsCourseServiceTokenProvider(
      RestClient.Builder restClientBuilder,
      String gatewayBaseUrl,
      String tokenPath,
      String clientIdParam,
      String clientSecretParam) {
    this(
        tokenClient(restClientBuilder, gatewayBaseUrl),
        tokenPath,
        clientIdParam,
        clientSecretParam,
        new Target(DEFAULT_SCOPE, DEFAULT_AUDIENCE),
        Clock.systemUTC());
  }

  /** @param builder builder de RestClient
   * @param gatewayBaseUrl URL base del Gateway
   * @param clientId client ID registrado
   * @param clientSecret client secret
   * @param target scope y audiencia a solicitar
   * @return instancia con su propia caché de token */
  public static ClientCredentialsCourseServiceTokenProvider forAudience(
      RestClient.Builder builder,
      String gatewayBaseUrl,
      String clientId,
      String clientSecret,
      Target target) {
    return new ClientCredentialsCourseServiceTokenProvider(
        tokenClient(builder, gatewayBaseUrl),
        "/api/users/public/auth/token", clientId, clientSecret, target, Clock.systemUTC());
  }

  /** @param builder builder de RestClient
   * @param baseUrl URL base del Gateway
   * @param clientId client ID registrado
   * @param clientSecret client secret
   * @param clock reloj para expiracion
   * @return nueva instancia para pruebas */
  public static ClientCredentialsCourseServiceTokenProvider withClock(
      RestClient.Builder builder,
      String baseUrl,
      String clientId,
      String clientSecret,
      Clock clock) {
    return new ClientCredentialsCourseServiceTokenProvider(
        tokenClient(builder, baseUrl),
        "/api/users/public/auth/token", clientId, clientSecret,
        new Target(DEFAULT_SCOPE, DEFAULT_AUDIENCE), clock);
  }

  private ClientCredentialsCourseServiceTokenProvider(
      RestClient restClientParam,
      String tokenPath,
      String clientIdParam,
      String clientSecretParam,
      Target targetParam,
      Clock clockParam) {
    this.restClient = restClientParam;
    this.tokenUri = Objects.requireNonNull(tokenPath, "tokenPath no puede ser nulo");
    this.configuredClientId = Objects.requireNonNull(clientIdParam, "clientId no puede ser nulo");
    this.configuredClientSecret = clientSecretParam != null ? clientSecretParam : "";
    this.scope = Objects.requireNonNull(targetParam.scope(), "scope no puede ser nulo");
    this.audience = Objects.requireNonNull(targetParam.audience(), "audience no puede ser nula");
    this.currentClock = Objects.requireNonNull(clockParam, "clock no puede ser nulo");
  }

  /** Acotado: corre dentro de llamadas de IA, como la de ai_enabled.
   * @param builder builder compartido; se clona para no tocar otro cliente
   * @param baseUrl URL base del Gateway
   * @return cliente sin redirects, que llevarían el secreto a otro host */
  private static RestClient tokenClient(RestClient.Builder builder, String baseUrl) {
    JdkClientHttpRequestFactory factory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(TOKEN_TIMEOUT)
                .build());
    factory.setReadTimeout(TOKEN_TIMEOUT);
    return builder.clone().baseUrl(baseUrl).requestFactory(factory).build();
  }

  /** {@inheritDoc} */
  @Override
  public String getAccessToken() {
    Instant now = currentClock.instant();
    if (isTokenValid(now)) {
      return cachedToken;
    }
    failFastWhileBackingOff(now);

    synchronized (lock) {
      now = currentClock.instant();
      if (isTokenValid(now)) {
        return cachedToken;
      }
      // Quien esperaba el candado mientras otro hilo fallaba no vuelve a
      // intentar.
      failFastWhileBackingOff(now);
      try {
        return fetchNewToken(now);
      } catch (CodedException ex) {
        retryNotBefore = currentClock.instant().plus(FAILURE_BACKOFF);
        throw ex;
      }
    }
  }

  private void failFastWhileBackingOff(Instant now) {
    if (now.isBefore(retryNotBefore)) {
      throw new CodedException(
          CatalogCodes.SERVICE_UNAVAILABLE,
          TOKEN_ERROR,
          Map.of(
              "dependency", IDENTITY,
              "retryAfterSeconds", Math.max(1L, Duration.between(now, retryNotBefore).toSeconds())));
    }
  }

  private boolean isTokenValid(Instant now) {
    return cachedToken != null && now.isBefore(expiresAt);
  }

  private String fetchNewToken(Instant now) {
    TokenRequest request = new TokenRequest(
        configuredClientId, configuredClientSecret, GRANT_TYPE, scope, audience);
    TokenResponse response;
    try {
      response = restClient.post()
          .uri(tokenUri)
          .contentType(MediaType.APPLICATION_JSON)
          .accept(MediaType.APPLICATION_JSON)
          .body(request)
          .retrieve()
          .body(TokenResponse.class);
    } catch (RestClientResponseException ex) {
      LOGGER.error("Fallo HTTP al solicitar token M2M: status {}", ex.getStatusCode().value());
      throw CatalogCodes.unavailable(TOKEN_ERROR, IDENTITY, ex);
    } catch (RuntimeException ex) {
      LOGGER.error("Excepcion inesperada al solicitar token M2M hacia Users: {}", ex.getMessage());
      throw CatalogCodes.unavailable(TOKEN_ERROR, IDENTITY, ex);
    }

    if (response == null || response.resolvedToken() == null || response.resolvedToken().isBlank()) {
      LOGGER.error("Respuesta vacia o token nulo recibido desde Users token endpoint");
      throw CatalogCodes.unavailable(TOKEN_ERROR, IDENTITY, null);
    }

    long expiresIn = response.resolvedExpiresIn() > 0 ? response.resolvedExpiresIn() : DEFAULT_EXPIRES_IN_SECONDS;
    long effectiveTtl = Math.max(MIN_EFFECTIVE_TTL_SECONDS, expiresIn - EXPIRATION_BUFFER_SECONDS);

    this.cachedToken = response.resolvedToken();
    this.expiresAt = now.plusSeconds(effectiveTtl);

    LOGGER.debug("Nuevo token M2M emitido para audiencia {} con TTL efectivo de {}s", audience, effectiveTtl);
    return this.cachedToken;
  }

  /**
   * Qué se pide al emitir el token.
   * @param scope scope solicitado
   * @param audience audiencia solicitada
   */
  public record Target(String scope, String audience) { }

  /**
   * Request DTO del token; Users lo valida en snake_case (en camelCase da 400).
   * @param clientId id de cliente
   * @param clientSecret secreto
   * @param grantType grant
   * @param scope scope
   * @param audience audiencia
   */
  public record TokenRequest(
      @JsonProperty("client_id") String clientId,
      @JsonProperty("client_secret") String clientSecret,
      @JsonProperty("grant_type") String grantType,
      String scope,
      String audience
  ) { }

  /**
   * Response DTO de token M2M.
   * @param accessTokenSnake token en snake_case
   * @param accessTokenCamel token en camelCase
   * @param tokenType tipo de token
   * @param expiresInSnake segundos en snake_case
   * @param expiresInCamel segundos en camelCase
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record TokenResponse(
      @JsonProperty("access_token") String accessTokenSnake,
      @JsonProperty("accessToken") String accessTokenCamel,
      @JsonProperty("token_type") String tokenType,
      @JsonProperty("expires_in") Long expiresInSnake,
      @JsonProperty("expiresIn") Long expiresInCamel
  ) {
    /** @return token unificado. */
    public String resolvedToken() {
      return accessTokenCamel != null ? accessTokenCamel : accessTokenSnake;
    }

    /** @return vigencia unificada en segundos. */
    public long resolvedExpiresIn() {
      if (expiresInCamel != null) {
        return expiresInCamel;
      }
      return expiresInSnake != null ? expiresInSnake : 0L;
    }
  }
}
