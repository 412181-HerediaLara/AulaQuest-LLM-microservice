package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.CredentialField;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.exception.UnresolvedModelServerException;
import dev.langchain4j.model.openai.OpenAiChatModel;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Adapter para OpenAI, Groq y cualquier endpoint con el contrato de OpenAI
 * chat-completions. */
final class OpenAiCompatibleProviderAdapter implements AiProviderAdapter {
  /** Nombre del campo de credencial que guarda la API key. */
  private static final String API_KEY_FIELD = "apiKey";
  /** Nombre de host del loopback IPv4/IPv6 local. */
  private static final String LOCALHOST = "localhost";
  /** Capacidades soportadas por este adapter (chat, streaming, tools, etc.). */
  private static final ProviderCapabilities CAPABILITIES =
      new ProviderCapabilities(true, true, true, true, true, true, false, true);
  /** Timeout de conexión para todas las llamadas HTTP al proveedor. */
  private static final int CONNECT_TIMEOUT_SECONDS = 10;
  /** Tope de transporte de una llamada de embeddings (el plazo real lo pone el Gateway). */
  private static final int EMBEDDINGS_TIMEOUT_SECONDS = 30;
  /** Timeout del descubrimiento de modelos, más lento que una invocación normal. */
  private static final int MODEL_DISCOVERY_TIMEOUT_SECONDS = 20;
  /** Límite inferior (inclusive) del rango de códigos HTTP considerados éxito. */
  private static final int HTTP_SUCCESS_LOWER_BOUND = 200;
  /** Límite superior (exclusivo) del rango de códigos HTTP considerados éxito. */
  private static final int HTTP_SUCCESS_UPPER_BOUND_EXCLUSIVE = 300;
  /** Serializador JSON para armar/parsear payloads de la API OpenAI-compatible. */
  private final ObjectMapper json;
  /** Cliente HTTP usado para las llamadas que no pasan por el SDK de LangChain4j. */
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(CONNECT_TIMEOUT_SECONDS)).build();

  OpenAiCompatibleProviderAdapter(ObjectMapper jsonParam) {
    this.json = jsonParam;
  }

  @Override
  public ProviderDescriptor descriptor() {
    return new ProviderDescriptor(
        "openai-compatible",
        "OpenAI compatible",
        "1",
        List.of(
            new CredentialField("baseUrl", "URL base", false, true, "https://api.openai.com"),
            new CredentialField(API_KEY_FIELD, "API key", true, true, "Nunca se devuelve al cliente")),
        CAPABILITIES);
  }

  @Override
  public void validate(ProviderCredentialMaterial credential) {
    String baseUrl = credential.configuration("baseUrl");
    if (baseUrl == null || baseUrl.isBlank() || !esUrlSegura(baseUrl)) {
      throw invalidBaseUrl(null);
    }
    if (credential.secret(API_KEY_FIELD) == null || credential.secret(API_KEY_FIELD).isBlank()) {
      throw new ProviderException("INVALID_CREDENTIAL", "apiKey es obligatoria", null,
          ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION));
    }
  }

  /** HTTPS siempre; HTTP se admite solo contra loopback (servidores locales).
   * @param baseUrl URL base a validar
   * @return {@code true} si la URL es HTTPS, o HTTP apuntando a loopback */
  private boolean esUrlSegura(String baseUrl) {
    URI uri;
    try {
      uri = URI.create(baseUrl);
    } catch (IllegalArgumentException exception) {
      throw invalidBaseUrl(exception);
    }
    String scheme =
        uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
    boolean https = "https".equals(scheme);
    return https || ("http".equals(scheme) && esLoopback(uri.getHost()));
  }

  private boolean esLoopback(String host) {
    if (host == null) {
      return false;
    }
    boolean isLocalhost = LOCALHOST.equalsIgnoreCase(host);
    if (isLocalhost) {
      return true;
    }
    try {
      return java.util.Arrays.stream(java.net.InetAddress.getAllByName(host))
          .anyMatch(java.net.InetAddress::isLoopbackAddress);
    } catch (java.net.UnknownHostException exception) {
      return false;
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
      JsonNode values = json.readTree(send(request)).path("data");
      return values.findValuesAsText("id").stream()
          .filter(value -> !value.isBlank())
          .sorted()
          .map(value -> new ModelDescriptor(value, value, null, CAPABILITIES, Map.of()))
          .toList();
    } catch (java.io.IOException exception) {
      throw new ProviderException(
          "MODEL_DISCOVERY_FAILED", "No se pudieron descubrir modelos", exception);
    }
  }

  @Override
  public ProviderReply invoke(
      ProviderCredentialMaterial credential, ProviderInvocation invocation) {
    validate(credential);
    try {
      InferenceSettings settings = invocation.settings();
      var builder =
          OpenAiChatModel.builder()
              .baseUrl(baseUrl(credential))
              .apiKey(credential.secret(API_KEY_FIELD))
              .modelName(invocation.modelId())
              .timeout(invocation.effectiveTimeout())
              .maxCompletionTokens(settings.maxOutputTokens())
              .logRequests(false)
              .logResponses(false);
      if (settings.temperature() != null) {
        builder.temperature(settings.temperature());
      }
      if (settings.topP() != null) {
        builder.topP(settings.topP());
      }
      if (settings.seed() != null) {
        builder.seed(Math.toIntExact(settings.seed()));
      }
      if (!invocation.providerRetriesAllowed()) {
        builder.maxRetries(0);
      }
      return new ProviderReply(builder.build().chat(invocation.prompt()), 0, 0, null);
    } catch (Exception exception) {
      throw ProviderFailureNormalizer.normalize(
          "El proveedor OpenAI compatible no pudo responder", exception, OpenAiCompatibleProviderAdapter::sdkSignal);
    }
  }

  /** Embeddings por la API compatible con OpenAI ({@code POST /v1/embeddings},
   * LLM-EP09-H03, #3952). El timeout total lo aplica el AI Gateway; acá solo
   * hay un tope de transporte. La API key va solo en el header.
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
    try {
      String body =
          json.writeValueAsString(Map.of("model", request.modelId(), "input", request.texts()));
      HttpRequest httpRequest =
          HttpRequest.newBuilder(URI.create(baseUrl(credential) + "/embeddings"))
              .timeout(Duration.ofSeconds(EMBEDDINGS_TIMEOUT_SECONDS))
              .header("Authorization", "Bearer " + credential.secret(API_KEY_FIELD))
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofString(body))
              .build();
      HttpResponse<String> response = http.send(httpRequest, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() < HTTP_SUCCESS_LOWER_BOUND
          || response.statusCode() >= HTTP_SUCCESS_UPPER_BOUND_EXCLUSIVE) {
        throw new ProviderException(
            "PROVIDER_HTTP_" + response.statusCode(),
            "El proveedor de embeddings respondió HTTP " + response.statusCode(),
            null,
            ProviderFailure.http(response.statusCode()));
      }
      return embeddingsFrom(json.readTree(response.body()), request.texts().size());
    } catch (java.io.IOException exception) {
      throw new ProviderException(
          "PROVIDER_CONNECTION_FAILED", "No se pudo conectar con el proveedor de embeddings",
          exception, ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE));
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new ProviderException(
          "PROVIDER_CONNECTION_FAILED", "No se pudo conectar con el proveedor de embeddings",
          exception, ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE));
    }
  }

  private static ProviderEmbeddings embeddingsFrom(JsonNode root, int expected) {
    float[][] vectors = new float[expected][];
    for (JsonNode item : root.path("data")) {
      int index = item.path("index").asInt(-1);
      if (index < 0 || index >= expected) {
        throw invalidEmbeddingsResponse();
      }
      JsonNode values = item.path("embedding");
      float[] vector = new float[values.size()];
      for (int i = 0; i < vector.length; i++) {
        vector[i] = (float) values.get(i).asDouble();
      }
      vectors[index] = vector;
    }
    for (float[] vector : vectors) {
      if (vector == null) {
        throw invalidEmbeddingsResponse();
      }
    }
    return new ProviderEmbeddings(
        java.util.Arrays.asList(vectors), root.path("usage").path("prompt_tokens").asInt(0));
  }

  private static ProviderException invalidEmbeddingsResponse() {
    return new ProviderException(
        "INVALID_PROVIDER_RESPONSE", "La respuesta de embeddings no trae un vector por texto", null,
        ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
  }

  private static ProviderFailure sdkSignal(Throwable cause) {
    return switch (cause) {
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

  private static ProviderException invalidBaseUrl(Throwable cause) {
    return new ProviderException("INVALID_CONFIGURATION", "baseUrl debe ser una URL HTTPS válida", cause,
        ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION));
  }

  private String baseUrl(ProviderCredentialMaterial credential) {
    String value = credential.configuration("baseUrl").replaceFirst("/+$", "");
    return value.endsWith("/v1") ? value : value + "/v1";
  }

  private String send(HttpRequest request) {
    try {
      HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() < HTTP_SUCCESS_LOWER_BOUND
          || response.statusCode() >= HTTP_SUCCESS_UPPER_BOUND_EXCLUSIVE) {
        throw new ProviderException(
            "PROVIDER_HTTP_" + response.statusCode(),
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
