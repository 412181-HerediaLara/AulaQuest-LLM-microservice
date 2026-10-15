package ar.edu.utn.frc.tup.piv.llm.provider.anthropic;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.CredentialField;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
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
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Adapter para el proveedor Anthropic (Claude), vía LangChain4j + HTTP directo
 * para el descubrimiento de modelos. */
final class AnthropicProviderAdapter implements AiProviderAdapter {
  /** Nombre del campo de credencial que guarda la API key. */
  private static final String API_KEY_FIELD = "apiKey";
  /** Capacidades soportadas por este adapter (chat, streaming, tools, etc.). */
  private static final ProviderCapabilities CAPABILITIES =
      new ProviderCapabilities(true, true, false, false, true, true, true, false);
  /** Timeout de conexión para todas las llamadas HTTP al proveedor. */
  private static final int CONNECT_TIMEOUT_SECONDS = 10;
  /** Timeout del descubrimiento de modelos, más lento que una invocación normal. */
  private static final int MODEL_DISCOVERY_TIMEOUT_SECONDS = 20;
  /** Límite inferior (inclusive) del rango de códigos HTTP considerados éxito. */
  private static final int HTTP_SUCCESS_LOWER_BOUND = 200;
  /** Límite superior (exclusivo) del rango de códigos HTTP considerados éxito. */
  private static final int HTTP_SUCCESS_UPPER_BOUND_EXCLUSIVE = 300;
  /** Serializador JSON para armar/parsear payloads de la API de Anthropic. */
  private final ObjectMapper json;
  /** Transporte HTTP sustituible para pruebas de respuestas del proveedor. */
  private final Function<HttpRequest, String> responseTransport;
  /** Cliente HTTP usado para las llamadas que no pasan por el SDK de LangChain4j. */
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(CONNECT_TIMEOUT_SECONDS)).build();

  AnthropicProviderAdapter(ObjectMapper jsonParam) {
    this(jsonParam, null);
  }

  AnthropicProviderAdapter(ObjectMapper jsonParam, Function<HttpRequest, String> transport) {
    this.json = jsonParam;
    this.responseTransport = transport == null ? this::send : transport;
  }

  @Override
  public ProviderDescriptor descriptor() {
    return new ProviderDescriptor(
        "anthropic",
        "Anthropic",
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
  public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
    validate(credential);
    try {
      HttpRequest request =
          HttpRequest.newBuilder(URI.create("https://api.anthropic.com/v1/models"))
              .timeout(Duration.ofSeconds(MODEL_DISCOVERY_TIMEOUT_SECONDS))
              .headers("x-api-key", credential.secret(API_KEY_FIELD), "anthropic-version", "2023-06-01")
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
      var payload = json.createObjectNode();
      payload.put("model", invocation.modelId());
      payload.put("max_tokens", settings.maxOutputTokens());
      payload.putArray("messages").addObject().put("role", "user").put("content", invocation.prompt());
      if (settings.temperature() != null) {
        payload.put("temperature", settings.temperature());
      }
      if (settings.topP() != null) {
        payload.put("top_p", settings.topP());
      }
      if (settings.topK() != null) {
        payload.put("top_k", settings.topK());
      }
      HttpRequest request = HttpRequest.newBuilder(URI.create("https://api.anthropic.com/v1/messages"))
          .timeout(invocation.effectiveTimeout())
          .headers("x-api-key", credential.secret(API_KEY_FIELD), "anthropic-version", "2023-06-01",
              "content-type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build();
      JsonNode response = json.readTree(responseTransport.apply(request));
      String text = response.path("content").findValuesAsText("text").stream()
          .collect(java.util.stream.Collectors.joining());
      JsonNode usage = response.path("usage");
      // Messages API returns the resolved model id.
      // It has no separate fingerprint field.
      Integer input = reportedToken(usage, "input_tokens");
      Integer output = reportedToken(usage, "output_tokens");
      return new ProviderReply(text, input == null ? 0 : input, output == null ? 0 : output,
          normalized(response.path("model").asText(null)), new ProviderReply.ReportedUsage(input, output));
    } catch (Exception exception) {
      throw ProviderFailureNormalizer.normalize(
          "Anthropic no pudo responder", exception, AnthropicProviderAdapter::sdkSignal);
    }
  }

  private static Integer reportedToken(JsonNode usage, String field) {
    JsonNode value = usage.path(field);
    return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
  }

  private static String normalized(String value) {
    return value == null || value.isBlank() ? null : value.trim();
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
          "PROVIDER_CONNECTION_FAILED", "No se pudo conectar con Anthropic", exception);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new ProviderException(
          "PROVIDER_CONNECTION_FAILED", "No se pudo conectar con Anthropic", exception);
    }
  }
}
