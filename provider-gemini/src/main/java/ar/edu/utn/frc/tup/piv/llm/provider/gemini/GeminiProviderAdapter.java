package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.CredentialField;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.EmbeddingInputType;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.HttpStreamTransport;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InvocationDeadlineExceededException;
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
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureNormalizer;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderStreamListener;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.SseStreaming;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamCancelledException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.exception.UnresolvedModelServerException;
import dev.langchain4j.model.googleai.GoogleAiEmbeddingModel;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.StreamSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Adapter para el proveedor Google Gemini, vía LangChain4j + HTTP directo
 * para el descubrimiento de modelos. */
final class GeminiProviderAdapter implements AiProviderAdapter {
  /** Avisos del descubrimiento de modelos; nunca registra la API key. */
  private static final Logger LOG = LoggerFactory.getLogger(GeminiProviderAdapter.class);
  /** Nombre del campo de credencial que guarda la API key. */
  private static final String API_KEY_FIELD = "apiKey";
  /** Cabecera documentada por Google para autenticar llamadas a Gemini API. */
  private static final String API_KEY_HEADER = "x-goog-api-key";
  /** URL base de la API REST de Gemini, incluida la versión beta de previews. */
  private static final String API_BASE_URL = "https://generativelanguage.googleapis.com/v1beta";
  /** Capacidades reales: descubre modelos, no implementa streaming real, pide
   * JSON con responseMimeType y acepta los parámetros de muestreo. */
  private static final ProviderCapabilities CAPABILITIES =
      new ProviderCapabilities(true, true, true, true, true, true, true, true, true);
  /** Dimensiones con las que se piden los embeddings: 768 (producto @768 de
   * ADR-023) para encajar con la columna `vector(768)` sin migrar.
   * `gemini-embedding-001` es 3072 nativo y admite este truncado. */
  private static final int EMBEDDING_DIMENSIONS = 768;
  /** Tope de transporte de una llamada de embeddings, como el de OpenAI: sin
   * él, el SDK deja el hilo esperando aunque el gateway ya haya cortado. */
  private static final int EMBEDDING_TIMEOUT_SECONDS = 30;
  /** Timeout de conexión para todas las llamadas HTTP al proveedor. */
  private static final int CONNECT_TIMEOUT_SECONDS = 10;
  /** Timeout del descubrimiento de modelos, más lento que una invocación normal. */
  private static final int MODEL_DISCOVERY_TIMEOUT_SECONDS = 20;
  /** Método de generación que anuncia el catálogo de Gemini. */
  private static final String GENERATE_CONTENT = "generateContent";
  /** Streaming variant of the generation method. */
  private static final String STREAM_GENERATE_CONTENT = "streamGenerateContent";
  /** Límite inferior (inclusive) del rango de códigos HTTP considerados éxito. */
  private static final int HTTP_SUCCESS_LOWER_BOUND = 200;
  /** Límite superior (exclusivo) del rango de códigos HTTP considerados éxito. */
  private static final int HTTP_SUCCESS_UPPER_BOUND_EXCLUSIVE = 300;
  /** Serializador JSON para armar/parsear payloads de la API de Gemini. */
  private final ObjectMapper json;
  /** Translates invocations to the generateContent payload. */
  private final GeminiRequestFactory requests;
  /** Transporte HTTP sustituible para pruebas de respuestas del proveedor. */
  private final Function<HttpRequest, String> responseTransport;
  /** Modelos de chat habilitados para descubrir y registrar. */
  private final java.util.Set<String> allowedModels;
  /** Opens the streaming calls; replaceable in tests. */
  private final HttpStreamTransport streamTransport;
  /** Cliente HTTP usado para las llamadas que no pasan por el SDK de LangChain4j. */
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(CONNECT_TIMEOUT_SECONDS)).build();

  GeminiProviderAdapter(ObjectMapper jsonParam) {
    this(jsonParam, null);
  }

  GeminiProviderAdapter(ObjectMapper jsonParam, Function<HttpRequest, String> transport) {
    this(jsonParam, transport, GeminiModelCatalog.normalizeAllowed(null));
  }

  GeminiProviderAdapter(ObjectMapper jsonParam, Function<HttpRequest, String> transport,
      java.util.Set<String> allowedModelsParam) {
    this(jsonParam, transport, allowedModelsParam, null);
  }

  GeminiProviderAdapter(ObjectMapper jsonParam, Function<HttpRequest, String> transport,
      java.util.Set<String> allowedModelsParam, HttpStreamTransport streamingTransport) {
    this.json = jsonParam;
    this.requests = new GeminiRequestFactory(jsonParam);
    this.streamTransport = streamingTransport == null
        ? new JdkHttpStreamTransport(http,
            (status, body) -> new ProviderException("PROVIDER_HTTP_" + status,
                "El proveedor respondió HTTP " + status, null, ProviderFailure.http(status)),
            "No se pudo conectar con Gemini")
        : streamingTransport;
    this.responseTransport = transport == null ? this::send : transport;
    this.allowedModels = allowedModelsParam;
  }

  @Override
  public ProviderDescriptor descriptor() {
    return new ProviderDescriptor(
        "gemini",
        "Google Gemini",
        "1",
        List.of(
            new CredentialField(API_KEY_FIELD, "API key", true, true, "Nunca se devuelve al cliente")),
        CAPABILITIES);
  }

  @Override
  public void validate(ProviderCredentialMaterial credential) {
    if (credential.secret(API_KEY_FIELD) == null || credential.secret(API_KEY_FIELD).isBlank()) {
      throw new ProviderException("INVALID_CREDENTIAL", "apiKey es obligatoria", null,
          ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION));
    }
  }

  @Override
  public boolean isRegistrable(Map<String, String> configuration, String modelId) {
    return GeminiModelCatalog.isOffered(modelId, allowedModels);
  }

  @Override
  public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
    validate(credential);
    try {
      HttpRequest request =
          HttpRequest.newBuilder(
                  URI.create(API_BASE_URL + "/models"))
              .timeout(Duration.ofSeconds(MODEL_DISCOVERY_TIMEOUT_SECONDS))
              .header(API_KEY_HEADER, credential.secret(API_KEY_FIELD))
              .GET()
              .build();
      JsonNode values = json.readTree(responseTransport.apply(request)).path("models");
      List<JsonNode> text = StreamSupport.stream(values.spliterator(), false)
          .filter(GeminiModelCatalog::supportsGenerateContent)
          .filter(model -> GeminiModelCatalog.isTextModel(model.path("name").asText()))
          .toList();
      List<ModelDescriptor> offered = text.stream()
          .filter(model -> GeminiModelCatalog.isOffered(model.path("name").asText(), allowedModels))
          .map(model -> GeminiModelCatalog.toDescriptor(model, CAPABILITIES))
          .filter(model -> !model.modelId().isBlank())
          .sorted(Comparator.comparing(ModelDescriptor::modelId))
          .toList();
      // Si Google renombra o retira el modelo de la lista, el selector queda
      // vacío sin error: se avisa para corregir la lista.
      if (offered.isEmpty() && !text.isEmpty()) {
        LOG.warn("Descubrimiento sin modelos en Gemini: publica {} de texto y ninguno está en su lista fija",
            text.size());
      }
      return offered;
    } catch (java.io.IOException exception) {
      throw new ProviderException(
          "MODEL_DISCOVERY_FAILED", "No se pudieron descubrir modelos", exception);
    }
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
      HttpRequest request = generateRequest(credential, invocation, format, false, invocation.effectiveTimeout());
      return ChatReplyMapper.map(json.readTree(responseTransport.apply(request)));
    } catch (Exception exception) {
      throw translateFailure(exception);
    }
  }

  @Override
  @SuppressWarnings("PMD.AvoidRethrowingException")
  public ProviderReply stream(ProviderCredentialMaterial credential, ProviderInvocation invocation,
      ProviderStreamListener listener, StreamControl control) {
    validate(credential);
    try {
      Duration deadline = invocation.effectiveTimeout();
      HttpRequest request = generateRequest(credential, invocation, null, true, deadline);
      return SseStreaming.run(streamTransport, request, deadline, control, listener,
          new GeminiStreamParser(json));
    } catch (StreamCancelledException | InvocationDeadlineExceededException stopped) {
      throw stopped;
    } catch (Exception exception) {
      throw translateFailure(exception);
    }
  }

  private HttpRequest generateRequest(ProviderCredentialMaterial credential, ProviderInvocation invocation,
      ResponseFormat format, boolean stream, Duration timeout) throws java.io.IOException {
    ObjectNode payload = requests.payload(invocation, format);
    String model = URLEncoder.encode(invocation.modelId(), StandardCharsets.UTF_8);
    String method = stream ? STREAM_GENERATE_CONTENT + "?alt=sse" : GENERATE_CONTENT;
    return HttpRequest.newBuilder(URI.create(API_BASE_URL + "/models/" + model + ":" + method))
        .timeout(timeout)
        .header(API_KEY_HEADER, credential.secret(API_KEY_FIELD))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build();
  }


  /** Conserva la clasificación HTTP de send(); normaliza solo lo demás.
   * @param exception fallo capturado durante la invocación
   * @return la excepción original si ya es SPI, o su normalización */
  private static RuntimeException translateFailure(Exception exception) {
    // La respuesta HTTP ya viene clasificada por send(): se conserva.
    if (exception instanceof ProviderException providerException) {
      return providerException;
    }
    return ProviderFailureNormalizer.normalize(
        "Gemini no pudo responder", exception, GeminiProviderAdapter::sdkSignal);
  }

  @Override
  public ProviderEmbeddings embed(
      ProviderCredentialMaterial credential, ProviderEmbeddingRequest request) {
    validate(credential);
    if (request.texts().isEmpty()) {
      return new ProviderEmbeddings(List.of(), 0);
    }
    try {
      var model =
          GoogleAiEmbeddingModel.builder()
              .apiKey(credential.secret(API_KEY_FIELD))
              .modelName(request.modelId())
              .outputDimensionality(EMBEDDING_DIMENSIONS)
              .taskType(taskType(request.inputType()))
              .timeout(Duration.ofSeconds(EMBEDDING_TIMEOUT_SECONDS))
              .logRequests(false)
              .logResponses(false)
              .build();
      var segments = request.texts().stream().map(TextSegment::from).toList();
      var response = model.embedAll(segments);
      List<float[]> vectors =
          response.content() == null
              ? List.of()
              : response.content().stream().map(Embedding::vector).toList();
      var usage = response.tokenUsage();
      int tokens = usage == null || usage.inputTokenCount() == null ? 0 : usage.inputTokenCount();
      return new ProviderEmbeddings(vectors, tokens);
    } catch (Exception exception) {
      throw ProviderFailureNormalizer.normalize(
          "Gemini no pudo vectorizar", exception, GeminiProviderAdapter::sdkSignal);
    }
  }

  private static GoogleAiEmbeddingModel.TaskType taskType(EmbeddingInputType inputType) {
    return inputType == EmbeddingInputType.QUERY
        ? GoogleAiEmbeddingModel.TaskType.RETRIEVAL_QUERY
        : GoogleAiEmbeddingModel.TaskType.RETRIEVAL_DOCUMENT;
  }

  private static ProviderFailure sdkSignal(Throwable cause) {
    return switch (cause) {
      case ProviderException provider -> provider.metadata();
      case HttpException http -> ProviderFailure.http(http.statusCode());
      case AuthenticationException access -> ProviderFailure.of(ProviderFailureCategory.ACCESS_DENIED);
      case ModelNotFoundException missing -> ProviderFailure.of(ProviderFailureCategory.RESOURCE_NOT_FOUND);
      case InvalidRequestException request -> ProviderFailure.of(ProviderFailureCategory.INVALID_REQUEST);
      case RateLimitException capacity -> ProviderFailure.of(ProviderFailureCategory.CAPACITY_LIMITED);
      case TimeoutException timeout -> ProviderFailure.of(ProviderFailureCategory.TIMEOUT);
      case InternalServerException processing -> ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE);
      case UnresolvedModelServerException address -> ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE);
      default -> ProviderFailure.UNKNOWN;
    };
  }

  private String send(HttpRequest request) {
    try {
      HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() < HTTP_SUCCESS_LOWER_BOUND
          || response.statusCode() >= HTTP_SUCCESS_UPPER_BOUND_EXCLUSIVE) {
        throw new ProviderException(
            "PROVIDER_HTTP_" + response.statusCode(),
            "El proveedor respondió HTTP " + response.statusCode(), null,
            ProviderFailure.http(response.statusCode()));
      }
      return response.body();
    } catch (java.io.IOException exception) {
      throw new ProviderException(
          "PROVIDER_CONNECTION_FAILED", "No se pudo conectar con Gemini", exception);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new ProviderException(
          "PROVIDER_CONNECTION_FAILED", "No se pudo conectar con Gemini", exception);
    }
  }
}
