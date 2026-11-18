package ar.edu.utn.frc.tup.piv.llm.adapter.out.codex;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChatGptCodexAuthPort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Cliente del servicio de autorización de la cuenta de ChatGPT. Ningún
 * mensaje de error copia el cuerpo del proveedor, y ninguna representación de
 * los valores intercambiados muestra tokens, códigos ni el handle. */
@Component
public class ChatGptCodexAuthClient implements ChatGptCodexAuthPort {
  /** Ruta del pedido de código para el dispositivo. */
  private static final String USERCODE_PATH = "/api/accounts/deviceauth/usercode";
  /** Ruta de la consulta del estado del código. */
  private static final String DEVICE_TOKEN_PATH = "/api/accounts/deviceauth/token";
  /** Ruta del canje de tokens. */
  private static final String OAUTH_TOKEN_PATH = "/oauth/token";
  /** Página donde el alumno escribe el código. */
  private static final String VERIFICATION_PATH = "/codex/device";
  /** Redirección que exige el canje por dispositivo. */
  private static final String REDIRECT_URI = "https://auth.openai.com/deviceauth/callback";
  /** Alcance que se pide al refrescar. */
  private static final String SCOPE = "openid profile email";
  /** Claim que trae los datos de la cuenta. */
  private static final String AUTH_CLAIM = "https://api.openai.com/auth";
  /** Claim con el identificador de la cuenta. */
  private static final String ACCOUNT_CLAIM = "chatgpt_account_id";
  /** Claim con el plan de la cuenta. */
  private static final String PLAN_CLAIM = "chatgpt_plan_type";
  /** Conexión y lectura acotadas. */
  private static final Duration TIMEOUT = Duration.ofSeconds(20);
  /** Códigos con los que el proveedor dice que la autorización sigue pendiente. */
  private static final int FORBIDDEN = 403;
  /** Código con el que el proveedor dice que la autorización expiró. */
  private static final int NOT_FOUND = 404;
  /** Código de credencial rechazada. */
  private static final int UNAUTHORIZED = 401;
  /** Código de pedido inválido. */
  private static final int BAD_REQUEST = 400;

  /** Cliente con la URL base del proveedor. */
  private final RestClient client;
  /** Lector del JSON de las respuestas. */
  private final ObjectMapper json;
  /** Identificador del cliente de la integración. */
  private final String clientId;
  /** Página de verificación que se informa al alumno. */
  private final String verificationUri;
  /** Reloj del servicio. */
  private final Clock clock;

  /** @param builder builder de {@link RestClient}
   * @param authBaseUrl URL base del servicio de autorización
   * @param clientIdParam identificador del cliente de la integración
   * @param jsonParam lector del JSON
   * @param clockParam reloj del servicio */
  public ChatGptCodexAuthClient(RestClient.Builder builder,
      @Value("${llm.chatgpt-codex.auth-base-url:https://auth.openai.com}") String authBaseUrl,
      @Value("${llm.chatgpt-codex.client-id:}") String clientIdParam,
      ObjectMapper jsonParam, Clock clockParam) {
    this.client = hardened(builder, authBaseUrl);
    this.json = jsonParam;
    this.clientId = clientIdParam;
    this.verificationUri = authBaseUrl + VERIFICATION_PATH;
    this.clock = clockParam;
  }

  private static RestClient hardened(RestClient.Builder builder, String baseUrl) {
    var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(TIMEOUT).build());
    factory.setReadTimeout(TIMEOUT);
    return builder.clone().baseUrl(baseUrl).requestFactory(factory).build();
  }

  /** {@inheritDoc} */
  @Override
  public DeviceCode requestDeviceCode() {
    try {
      JsonNode body = client.post().uri(USERCODE_PATH).contentType(MediaType.APPLICATION_JSON)
          .body(Map.of("client_id", clientId)).retrieve().body(JsonNode.class);
      return new DeviceCode(CodexAuthResponses.text(body, "device_auth_id"),
          CodexAuthResponses.text(body, "user_code"), verificationUri, CodexAuthResponses.intervalOf(body),
          CodexAuthResponses.expiresOf(body, clock.instant()));
    } catch (RestClientResponseException failure) {
      throw authFailure(failure);
    } catch (RuntimeException failure) {
      throw transportFailure(failure);
    }
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Grant> pollAuthorization(String deviceAuthId, String userCode) {
    try {
      JsonNode body = client.post().uri(DEVICE_TOKEN_PATH).contentType(MediaType.APPLICATION_JSON)
          .body(Map.of("device_auth_id", deviceAuthId, "user_code", userCode))
          .retrieve().body(JsonNode.class);
      return Optional.of(new Grant(CodexAuthResponses.text(body, "authorization_code"),
          CodexAuthResponses.text(body, "code_verifier")));
    } catch (RestClientResponseException failure) {
      int status = failure.getStatusCode().value();
      if (status == FORBIDDEN) {
        return Optional.empty();
      }
      if (status == NOT_FOUND) {
        throw new ProviderException(AUTHORIZATION_EXPIRED, "El intento de conexión con ChatGPT venció", failure,
            ProviderFailure.http(status));
      }
      throw authFailure(failure);
    } catch (RuntimeException failure) {
      throw transportFailure(failure);
    }
  }

  /** {@inheritDoc} */
  @Override
  public Tokens exchangeAuthorization(String authorizationCode, String codeVerifier) {
    MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
    form.add("grant_type", "authorization_code");
    form.add("code", authorizationCode);
    form.add("code_verifier", codeVerifier);
    form.add("client_id", clientId);
    form.add("redirect_uri", REDIRECT_URI);
    return tokens(form, false);
  }

  /** {@inheritDoc} */
  @Override
  public Tokens refresh(String refreshToken) {
    MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
    form.add("grant_type", "refresh_token");
    form.add("refresh_token", refreshToken);
    form.add("client_id", clientId);
    form.add("scope", SCOPE);
    return tokens(form, true);
  }

  private Tokens tokens(MultiValueMap<String, String> form, boolean refresh) {
    JsonNode body = postForm(form, refresh);
    String access = CodexAuthResponses.text(body, "access_token");
    String refreshToken = CodexAuthResponses.text(body, "refresh_token");
    if (access == null || refreshToken == null) {
      throw new ProviderException("CHATGPT_CODEX_AUTH_FAILED",
          "La cuenta de ChatGPT devolvió una respuesta incompleta", null,
          ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
    }
    JsonNode account = CodexAuthResponses.claimsOf(json, access).path(AUTH_CLAIM);
    return new Tokens(access, refreshToken, CodexAuthResponses.text(account, ACCOUNT_CLAIM),
        CodexAuthResponses.text(account, PLAN_CLAIM), CodexAuthResponses.expiresInOf(body));
  }

  private JsonNode postForm(MultiValueMap<String, String> form, boolean refresh) {
    try {
      return client.post().uri(OAUTH_TOKEN_PATH)
          .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
          .retrieve().body(JsonNode.class);
    } catch (RestClientResponseException failure) {
      int status = failure.getStatusCode().value();
      if (refresh && (status == BAD_REQUEST || status == UNAUTHORIZED)) {
        throw new ProviderException("CHATGPT_CODEX_REFRESH_REJECTED",
            "La cuenta de ChatGPT rechazó el refresco", failure,
            ProviderFailure.of(ProviderFailureCategory.ACCESS_DENIED));
      }
      throw authFailure(failure);
    } catch (RuntimeException failure) {
      throw transportFailure(failure);
    }
  }

  private static ProviderException authFailure(RestClientResponseException failure) {
    return new ProviderException("CHATGPT_CODEX_AUTH_FAILED", "La cuenta de ChatGPT no pudo autorizar la conexión",
        failure, ProviderFailure.http(failure.getStatusCode().value()));
  }

  private static ProviderException transportFailure(RuntimeException failure) {
    return new ProviderException("CHATGPT_CODEX_AUTH_UNAVAILABLE",
        "El servicio de autorización de ChatGPT no está disponible", failure,
        ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE));
  }

  /** {@inheritDoc} */
  @Override
  public String toString() {
    return "ChatGptCodexAuthClient[base=" + URI.create(verificationUri).getHost() + "]";
  }
}
