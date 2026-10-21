package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;

/** Embeddings por la API compatible con OpenAI ({@code POST /v1/embeddings},
 * LLM-EP09-H03, #3952). El timeout total lo aplica el AI Gateway; acá solo hay
 * un tope de transporte. La API key va solo en el header. */
final class OpenAiEmbeddingsClient {
  /** Tope de transporte de una llamada de embeddings. */
  private static final int TIMEOUT_SECONDS = 30;
  /** Límite inferior (inclusive) de los códigos HTTP de éxito. */
  private static final int HTTP_SUCCESS_LOWER_BOUND = 200;
  /** Límite superior (exclusivo) de los códigos HTTP de éxito. */
  private static final int HTTP_SUCCESS_UPPER_BOUND_EXCLUSIVE = 300;
  /** Código de falla de conexión con el proveedor. */
  private static final String CONNECTION_FAILED = "PROVIDER_CONNECTION_FAILED";
  /** Mensaje de falla de conexión con el proveedor de embeddings. */
  private static final String CONNECTION_MESSAGE =
      "No se pudo conectar con el proveedor de embeddings";

  /** Serializador JSON del pedido y la respuesta. */
  private final ObjectMapper json;
  /** Cliente HTTP compartido con el adapter. */
  private final HttpClient http;

  OpenAiEmbeddingsClient(ObjectMapper jsonParam, HttpClient httpParam) {
    this.json = jsonParam;
    this.http = httpParam;
  }

  /** @param baseUrl URL base ya normalizada (termina en {@code /v1})
   * @param apiKey API key, que solo viaja en el header
   * @param request modelo y textos, no vacíos
   * @return un vector por texto, en el orden pedido, con los tokens informados */
  ProviderEmbeddings embed(String baseUrl, String apiKey, ProviderEmbeddingRequest request) {
    try {
      String body =
          json.writeValueAsString(Map.of("model", request.modelId(), "input", request.texts()));
      HttpRequest httpRequest =
          HttpRequest.newBuilder(URI.create(baseUrl + "/embeddings"))
              .timeout(Duration.ofSeconds(TIMEOUT_SECONDS))
              .header("Authorization", "Bearer " + apiKey)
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
            OpenAiEconomicFailure.from(response.statusCode(), response.body(), json));
      }
      return fromResponse(json.readTree(response.body()), request.texts().size());
    } catch (IOException exception) {
      throw connectionFailed(exception);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw connectionFailed(exception);
    }
  }

  private static ProviderEmbeddings fromResponse(JsonNode root, int expected) {
    float[][] vectors = new float[expected][];
    for (JsonNode item : root.path("data")) {
      int index = item.path("index").asInt(-1);
      if (index < 0 || index >= expected) {
        throw invalidResponse();
      }
      vectors[index] = toVector(item.path("embedding"));
    }
    for (float[] vector : vectors) {
      if (vector == null) {
        throw invalidResponse();
      }
    }
    return new ProviderEmbeddings(
        Arrays.asList(vectors), root.path("usage").path("prompt_tokens").asInt(0));
  }

  private static float[] toVector(JsonNode values) {
    float[] vector = new float[values.size()];
    for (int i = 0; i < vector.length; i++) {
      vector[i] = (float) values.get(i).asDouble();
    }
    return vector;
  }

  private static ProviderException connectionFailed(Exception cause) {
    return new ProviderException(
        CONNECTION_FAILED, CONNECTION_MESSAGE, cause,
        ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE));
  }

  private static ProviderException invalidResponse() {
    return new ProviderException(
        "INVALID_PROVIDER_RESPONSE", "La respuesta de embeddings no trae un vector por texto", null,
        ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
  }
}
