package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.CredentialField;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.HttpStreamTransport;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.JdkHttpStreamTransport;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderStreamListener;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.SseStreaming;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Adapter para OpenAI, Groq y cualquier endpoint con el contrato de OpenAI
 * chat-completions. */
final class OpenAiCompatibleProviderAdapter implements AiProviderAdapter {
  /** Avisos del descubrimiento de modelos; nunca registra la API key. */
  private static final Logger LOG = LoggerFactory.getLogger(OpenAiCompatibleProviderAdapter.class);
  /** Nombre del campo de credencial que guarda la API key. */
  private static final String API_KEY_FIELD = "apiKey";
  /** Nombre del campo de credencial que guarda la URL base. */
  private static final String BASE_URL_FIELD = "baseUrl";
  /** Nombre del campo de credencial con el header de sesión (opcional). */
  private static final String SESSION_HEADER_FIELD = "sessionHeader";
  /** Forma válida de un nombre de header de sesión. */
  private static final Pattern SESSION_HEADER_NAME = Pattern.compile("^[A-Za-z0-9-]{1,64}$");
  /** Headers que el cliente HTTP del JDK rechaza o que pisarían la autenticación. */
  private static final Set<String> RESERVED_HEADERS = Set.of(
      "authorization", "content-type", "connection", "content-length", "expect", "host", "upgrade");
  /** Capacidades soportadas por este adapter (chat, streaming, tools, etc.). */
  private static final ProviderCapabilities CAPABILITIES =
      new ProviderCapabilities(true, true, true, true, true, true, false, true, true);
  /** Timeout de conexión para todas las llamadas HTTP al proveedor. */
  private static final int CONNECT_TIMEOUT_SECONDS = 10;
  /** Timeout del descubrimiento de modelos, más lento que una invocación normal. */
  private static final int MODEL_DISCOVERY_TIMEOUT_SECONDS = 20;
  /** Límite inferior (inclusive) del rango de códigos HTTP considerados éxito. */
  private static final int HTTP_SUCCESS_LOWER_BOUND = 200;
  /** Límite superior (exclusivo) del rango de códigos HTTP considerados éxito. */
  private static final int HTTP_SUCCESS_UPPER_BOUND_EXCLUSIVE = 300;
  /** Serializador JSON para armar/parsear payloads de la API OpenAI-compatible. */
  private final ObjectMapper json;
  /** Transporte HTTP que ejecuta la solicitud y devuelve el cuerpo de la respuesta. */
  private final Function<HttpRequest, String> responseTransport;
  /** Cliente HTTP usado para las llamadas que no pasan por el SDK de LangChain4j. */
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(CONNECT_TIMEOUT_SECONDS)).build();

  /** Opens the streaming calls; replaceable in tests. */
  private final HttpStreamTransport streamTransport;

  /** Embeddings por HTTP (#3952). */
  private final OpenAiEmbeddingsClient embeddings;
  /** Construye las solicitudes de chat conforme al contrato OpenAI-compatible. */
  private final OpenAiCompatibleRequestFactory requests;
  /** Lee respuestas de chat y conserva los metadatos informados por el proveedor. */
  private final OpenAiCompatibleResponseParser responses;

  OpenAiCompatibleProviderAdapter(ObjectMapper jsonParam) {
    this(jsonParam, null);
  }

  OpenAiCompatibleProviderAdapter(ObjectMapper jsonParam, Function<HttpRequest, String> transport) {
    this(jsonParam, transport, null);
  }

  OpenAiCompatibleProviderAdapter(ObjectMapper jsonParam, Function<HttpRequest, String> transport,
      HttpStreamTransport streamingTransport) {
    this.json = jsonParam;
    this.streamTransport = streamingTransport == null
        ? new JdkHttpStreamTransport(http,
            (status, body) -> OpenAiErrorBody.exception(status, body, jsonParam,
                "El proveedor respondió HTTP " + status),
            "No se pudo conectar con el proveedor")
        : streamingTransport;
    this.embeddings = new OpenAiEmbeddingsClient(jsonParam, http);
    this.responseTransport = transport == null ? this::send : transport;
    this.requests = new OpenAiCompatibleRequestFactory(jsonParam);
    this.responses = new OpenAiCompatibleResponseParser(jsonParam);
  }

  @Override
  public ProviderDescriptor descriptor() {
    return new ProviderDescriptor(
        "openai-compatible",
        "OpenAI compatible",
        "1",
        List.of(
            new CredentialField(BASE_URL_FIELD, "URL base", false, true, "https://api.openai.com"),
            new CredentialField(SESSION_HEADER_FIELD, "Header de sesión", false, false,
                "Opcional. Ej.: x-opencode-session"),
            new CredentialField(API_KEY_FIELD, "API key", true, true, "Nunca se devuelve al cliente")),
        CAPABILITIES);
  }

  @Override
  public void validate(ProviderCredentialMaterial credential) {
    String baseUrl = credential.configuration(BASE_URL_FIELD);
    if (baseUrl == null || baseUrl.isBlank() || !OpenAiBaseUrlPolicy.isSafe(baseUrl)) {
      throw OpenAiBaseUrlPolicy.invalid(null);
    }
    String sessionHeader = credential.configuration(SESSION_HEADER_FIELD);
    if (sessionHeader != null && !sessionHeader.isBlank()
        && (!SESSION_HEADER_NAME.matcher(sessionHeader).matches()
            || RESERVED_HEADERS.contains(sessionHeader.toLowerCase(Locale.ROOT)))) {
      throw new ProviderException("INVALID_CONFIGURATION", "sessionHeader no es un nombre de header válido", null,
          ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION));
    }
    if (credential.secret(API_KEY_FIELD) == null || credential.secret(API_KEY_FIELD).isBlank()) {
      throw new ProviderException("INVALID_CREDENTIAL", "apiKey es obligatoria", null,
          ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION));
    }
  }

  @Override
  public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
    validate(credential);
    try {
      HttpRequest request =
          HttpRequest.newBuilder(URI.create(baseUrl(credential) + "/models"))
              .timeout(Duration.ofSeconds(MODEL_DISCOVERY_TIMEOUT_SECONDS))
              .header("Authorization", "Bearer " + credential.secret(API_KEY_FIELD))
              .GET()
              .build();
      JsonNode values = json.readTree(responseTransport.apply(request)).path("data");
      String baseUrl = baseUrl(credential);
      var page = OpenAiCompatibleModelCatalog.offeredModels(values, baseUrl, this::capabilitiesFor);
      // Una lista fija que no coincide con nada de lo publicado suele ser un
      // modelo renombrado o dado de baja: el selector queda sin chat y sin error.
      // Un host solo de moderación (OpenAI oficial) no ofrece chat a propósito.
      if (page.offered().size() == page.moderationCount() && page.chatCount() > 0
          && OpenAiModelCatalog.hasFixedChatList(baseUrl)) {
        LOG.warn("Descubrimiento sin modelos en {}: publica {} de chat y ninguno está en su lista fija",
            OpenAiModelCatalog.host(baseUrl), page.chatCount());
      }
      return page.offered();
    } catch (java.io.IOException exception) {
      throw new ProviderException(
          "MODEL_DISCOVERY_FAILED", "No se pudieron descubrir modelos", exception);
    }
  }

  @Override
  public boolean isRegistrable(Map<String, String> configuration, String modelId) {
    return OpenAiModelCatalog.isRegistrable(configuration.get(BASE_URL_FIELD), modelId);
  }

  @Override
  public boolean registersEmbeddings(Map<String, String> configuration) {
    return !OpenAiModelCatalog.isModerationOnly(configuration.get(BASE_URL_FIELD));
  }

  @Override
  public ProviderCapabilities capabilitiesFor(String modelId) {
    return OpenAiModelCatalog.capabilitiesFor(modelId, CAPABILITIES);
  }

  @Override
  public ProviderReply invoke(
      ProviderCredentialMaterial credential, ProviderInvocation invocation) {
    return invoke(credential, invocation, null);
  }

  @Override
  public ProviderReply invoke(
      ProviderCredentialMaterial credential, ProviderInvocation invocation, ResponseFormat format) {
    validate(credential);
    try {
      if (invocation.decision() != null) {
        return new OpenAiDecisionClient(json, responseTransport)
            .invoke(baseUrl(credential), credential.secret(API_KEY_FIELD), invocation);
      }
      HttpRequest request = withSessionHeader(credential, invocation, requests.create(
          baseUrl(credential), credential.secret(API_KEY_FIELD), invocation, format));
      return responses.parse(responseTransport.apply(request),
          ToolCallNormalizer.forInvocation(json, invocation));
    } catch (ProviderException unparsed) {
      // Keeps its own code so the gateway can tell leaked markup from other failures.
      throw ToolCallNormalizer.UNPARSED_CODE.equals(unparsed.code())
          ? unparsed : OpenAiCompatibleFailureMapper.normalize(unparsed);
    } catch (Exception exception) {
      throw OpenAiCompatibleFailureMapper.normalize(exception);
    }
  }

  @Override
  public ProviderReply stream(ProviderCredentialMaterial credential, ProviderInvocation invocation,
      ProviderStreamListener listener, StreamControl control) {
    if (invocation.decision() != null) {
      return AiProviderAdapter.super.stream(credential, invocation, listener, control);
    }
    validate(credential);
    try {
      Duration deadline = invocation.effectiveTimeout();
      HttpRequest request = withSessionHeader(credential, invocation, requests.create(
          baseUrl(credential), credential.secret(API_KEY_FIELD), invocation, null, true));
      return SseStreaming.run(new SseStreaming.Target(streamTransport, request, deadline), control, listener,
          new OpenAiStreamParser(json, ToolCallNormalizer.forInvocation(json, invocation)));
    } catch (Exception exception) {
      throw SseStreaming.failure(exception, failure -> failure instanceof ProviderException unparsed
          && ToolCallNormalizer.UNPARSED_CODE.equals(unparsed.code())
          ? unparsed : OpenAiCompatibleFailureMapper.normalize(failure));
    }
  }

  /** Embeddings por la API compatible con OpenAI (LLM-EP09-H03, #3952).
   * @param credential credencial con baseUrl y apiKey
   * @param request modelo y textos
   * @return un vector por texto, en el orden pedido, con los tokens informados */
  @Override
  public ProviderEmbeddings embed(
      ProviderCredentialMaterial credential, ProviderEmbeddingRequest request) {
    validate(credential);
    if (request.texts().isEmpty()) {
      return new ProviderEmbeddings(List.of(), 0);
    }
    return embeddings.embed(baseUrl(credential), credential.secret(API_KEY_FIELD), request);
  }


  private HttpRequest withSessionHeader(
      ProviderCredentialMaterial credential, ProviderInvocation invocation, HttpRequest request) {
    String name = credential.configuration(SESSION_HEADER_FIELD);
    if (name == null || name.isBlank()) {
      return request;
    }
    String sessionId = invocation.sessionId();
    // Un id ausente o con caracteres raros (CR/LF rompería el HttpClient)
    // cae al UUID por pedido.
    String value = sessionId != null && SESSION_HEADER_NAME.matcher(sessionId).matches()
        ? sessionId : UUID.randomUUID().toString();
    return HttpRequest.newBuilder(request, (header, current) -> true)
        .header(name, value).build();
  }

  private String baseUrl(ProviderCredentialMaterial credential) {
    String value = credential.configuration(BASE_URL_FIELD).replaceFirst("/+$", "");
    return value.endsWith("/v1") || value.endsWith("/openai") ? value : value + "/v1";
  }

  private String send(HttpRequest request) {
    try {
      HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() < HTTP_SUCCESS_LOWER_BOUND
          || response.statusCode() >= HTTP_SUCCESS_UPPER_BOUND_EXCLUSIVE) {
        throw OpenAiErrorBody.exception(response.statusCode(), response.body(), json,
            "El proveedor respondió HTTP " + response.statusCode());
      }
      return response.body();
    } catch (java.io.IOException exception) {
      throw new ProviderException(
          "PROVIDER_CONNECTION_FAILED", "No se pudo conectar con el proveedor", exception);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new ProviderException(
          "PROVIDER_CONNECTION_FAILED", "No se pudo conectar con el proveedor", exception);
    }
  }
}
