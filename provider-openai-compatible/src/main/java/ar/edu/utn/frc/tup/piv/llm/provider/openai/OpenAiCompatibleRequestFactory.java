package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpRequest;
import java.util.Locale;

/** Construye solicitudes HTTP para chat OpenAI-compatible. */
final class OpenAiCompatibleRequestFactory {
  /** Host de OpenRouter, que acepta preferencias de ruteo entre proveedores. */
  private static final String OPENROUTER_HOST = "openrouter.ai";
  /** Familia de modelos que acepta el esfuerzo de razonamiento. */
  private static final String GPT_OSS = "gpt-oss";
  /** Key of the role of a message. */
  private static final String ROLE = "role";
  /** Key of the content of a message. */
  private static final String CONTENT = "content";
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
    return create(baseUrl, apiKey, invocation, null);
  }

  /** @param baseUrl URL base normalizada del proveedor
   * @param apiKey secreto de la autorización
   * @param invocation parámetros y contenido de la invocación
   * @param format esquema de la salida, o {@code null}
   * @return solicitud de chat, con json_schema si hay formato
   * @throws JsonProcessingException si el payload no se serializa */
  HttpRequest create(String baseUrl, String apiKey, ProviderInvocation invocation, ResponseFormat format)
      throws JsonProcessingException {
    InferenceSettings settings = invocation.settings();
    var payload = json.createObjectNode();
    payload.put("model", invocation.modelId());
    payload.put("max_tokens", settings.maxOutputTokens());
    addMessages(payload, invocation);
    if (settings.temperature() != null) {
      payload.put("temperature", settings.temperature());
    }
    if (settings.topP() != null) {
      payload.put("top_p", settings.topP());
    }
    if (settings.seed() != null) {
      payload.put("seed", settings.seed());
    }
    // OpenRouter reparte cada pedido entre varios proveedores y por defecto
    // elige el más barato; con latency elige el que responde primero.
    boolean openRouter = OPENROUTER_HOST.equals(OpenAiModelCatalog.host(baseUrl));
    if (openRouter) {
      payload.putObject("provider").put("sort", "latency");
    }
    // Solo gpt-oss acepta low/medium/high: Groq rechaza el pedido entero si otro
    // modelo (por ejemplo qwen) recibe ese parámetro.
    if (settings.reasoningEffort() != null && invocation.modelId().contains(GPT_OSS)) {
      if (openRouter) {
        payload.putObject("reasoning").put("effort", settings.reasoningEffort());
      } else {
        payload.put("reasoning_effort", settings.reasoningEffort());
      }
    }
    if (format != null) {
      // strict=false: el modo estricto exige todo en required y
      // additionalProperties=false, y el esquema del llamador no lo cumple.
      var jsonSchema = payload.putObject("response_format").put("type", "json_schema")
          .putObject("json_schema");
      jsonSchema.put("name", format.name());
      jsonSchema.set("schema", json.readTree(format.jsonSchema()));
      jsonSchema.put("strict", false);
    }
    return HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
        .timeout(invocation.effectiveTimeout())
        .header("Authorization", "Bearer " + apiKey)
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)))
        .build();
  }

  private static void addMessages(ObjectNode payload, ProviderInvocation invocation) {
    var messages = payload.putArray("messages");
    if (invocation.messages() == null) {
      messages.addObject().put(ROLE, "user").put(CONTENT, invocation.prompt());
      return;
    }
    for (ChatMessage message : invocation.messages()) {
      messages.addObject().put(ROLE, message.role().name().toLowerCase(Locale.ROOT))
          .put(CONTENT, message.text());
    }
  }
}
