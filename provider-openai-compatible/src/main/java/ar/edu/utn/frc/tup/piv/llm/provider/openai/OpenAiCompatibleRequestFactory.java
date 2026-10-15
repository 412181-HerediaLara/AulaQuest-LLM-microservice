package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpRequest;

/** Construye solicitudes HTTP para chat OpenAI-compatible. */
final class OpenAiCompatibleRequestFactory {
  /** JSON serializador empleado para preparar el cuerpo del request. */
  private final ObjectMapper json;

  OpenAiCompatibleRequestFactory(ObjectMapper jsonMapper) {
    this.json = jsonMapper;
  }

  /** Crea una solicitud de chat con los parámetros opcionales de la invocación.
   * @param baseUrl URL base normalizada del proveedor
   * @param apiKey secreto que se envía en la autorización
   * @param invocation parámetros y contenido de la invocación
   * @return solicitud HTTP lista para el transporte
   * @throws JsonProcessingException si el payload no se puede serializar */
  HttpRequest create(String baseUrl, String apiKey, ProviderInvocation invocation)
      throws JsonProcessingException {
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
    if (settings.seed() != null) {
      payload.put("seed", settings.seed());
    }
    return HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
        .timeout(invocation.effectiveTimeout())
        .header("Authorization", "Bearer " + apiKey)
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)))
        .build();
  }
}
