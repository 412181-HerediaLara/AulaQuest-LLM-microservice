package ar.edu.utn.frc.tup.piv.llm.provider.codex;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.CredentialField;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.HttpStreamTransport;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.JdkHttpStreamTransport;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderStreamListener;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.SseStreaming;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.List;

/** Adapter for the Codex integration over the Responses API of a ChatGPT
 * account. Every call streams; {@link #invoke} just accumulates that stream. */
public final class ChatGptCodexProviderAdapter implements AiProviderAdapter {
  /** Provider key of the integration. */
  static final String PROVIDER_KEY = "chatgpt-codex";
  /** Display name of the provider. */
  static final String DISPLAY_NAME = "ChatGPT (Codex)";
  /** Credential field that carries the access token. */
  static final String ACCESS_TOKEN = "accessToken";
  /** Credential field that carries the refresh token. */
  static final String REFRESH_TOKEN = "refreshToken";
  /** Credential field that carries the ChatGPT account id. */
  static final String ACCOUNT_ID = "accountId";
  /** Credential field that carries the token expiration. */
  static final String EXPIRES_AT = "expiresAt";
  /** Configuration field that carries the base URL. */
  static final String BASE_URL = "baseUrl";
  /** Configuration field that carries the originator. */
  static final String ORIGINATOR = "originator";
  /** Capacities of the integration: real streaming and tools, no embeddings. */
  private static final ProviderCapabilities CAPABILITIES =
      new ProviderCapabilities(false, true, false, false, false, false, false, false, true);
  /** Connection timeout of the default transport. */
  private static final int CONNECT_TIMEOUT_SECONDS = 10;
  /** Message shown when the account cannot be reached. */
  private static final String CONNECTION_MESSAGE = "No se pudo conectar con la cuenta de ChatGPT";
  /** Listener used by {@link #invoke}, which only needs the assembled reply. */
  private static final ProviderStreamListener IGNORED = new ProviderStreamListener() { };

  /** JSON serializer of the request body. */
  private final ObjectMapper json;
  /** Requests translated to the Responses contract. */
  private final ChatGptCodexRequestFactory requests;
  /** Opens the streaming calls; replaceable in tests. */
  private final HttpStreamTransport streamTransport;

  /** @param jsonParam JSON serializer */
  ChatGptCodexProviderAdapter(ObjectMapper jsonParam) {
    this(jsonParam, null);
  }

  /** @param jsonParam JSON serializer
   * @param transportParam streaming transport, or {@code null} for the JDK one */
  ChatGptCodexProviderAdapter(ObjectMapper jsonParam, HttpStreamTransport transportParam) {
    this.json = jsonParam;
    this.requests = new ChatGptCodexRequestFactory(jsonParam);
    this.streamTransport = transportParam == null ? defaultTransport() : transportParam;
  }

  private static HttpStreamTransport defaultTransport() {
    HttpClient client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(CONNECT_TIMEOUT_SECONDS))
        .build();
    return new JdkHttpStreamTransport(client,
        (status, body) -> ChatGptCodexFailureMapper.http(status, body), CONNECTION_MESSAGE);
  }

  @Override
  public ProviderDescriptor descriptor() {
    return new ProviderDescriptor(
        PROVIDER_KEY,
        DISPLAY_NAME,
        "1",
        List.of(
            new CredentialField(BASE_URL, "URL base", false, true,
                "https://chatgpt.com/backend-api/codex"),
            new CredentialField(ACCESS_TOKEN, "Access token", true, true,
                "Credencial de la cuenta de ChatGPT"),
            new CredentialField(REFRESH_TOKEN, "Refresh token", true, false,
                "Credencial de la cuenta de ChatGPT"),
            new CredentialField(ACCOUNT_ID, "Account id", true, true,
                "Identificador de la cuenta de ChatGPT"),
            new CredentialField(EXPIRES_AT, "Expiración", true, false,
                "Fecha de expiración del access token")),
        CAPABILITIES);
  }

  @Override
  public void validate(ProviderCredentialMaterial credential) {
    if (isBlank(credential.secret(ACCESS_TOKEN))) {
      throw new ProviderException("INVALID_CREDENTIAL", "accessToken es obligatorio", null,
          ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION));
    }
    if (isBlank(credential.secret(ACCOUNT_ID))) {
      throw new ProviderException("INVALID_CREDENTIAL", "accountId es obligatorio", null,
          ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION));
    }
  }

  @Override
  public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
    return List.of();
  }

  @Override
  public ProviderReply invoke(ProviderCredentialMaterial credential, ProviderInvocation invocation) {
    return stream(credential, invocation, IGNORED, new StreamControl());
  }

  @Override
  public ProviderReply stream(ProviderCredentialMaterial credential, ProviderInvocation invocation,
      ProviderStreamListener listener, StreamControl control) {
    validate(credential);
    try {
      Duration deadline = invocation.effectiveTimeout();
      HttpRequest request = requests.create(credential, invocation, deadline);
      return SseStreaming.run(new SseStreaming.Target(streamTransport, request, deadline), control, listener,
          new ChatGptCodexStreamParser(json));
    } catch (Exception exception) {
      throw SseStreaming.failure(exception, ChatGptCodexFailureMapper::normalize);
    }
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
