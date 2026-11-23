package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ContentBlock;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpRequest;
import java.util.List;
import java.util.Locale;

/** Construye solicitudes HTTP para chat OpenAI-compatible. */
final class OpenAiCompatibleRequestFactory {
  /** Host of OpenAI, the only one documented to take a prompt cache key. */
  private static final String OPENAI_HOST = "api.openai.com";
  /** Host de OpenRouter, que acepta preferencias de ruteo entre proveedores. */
  private static final String OPENROUTER_HOST = "openrouter.ai";
  /** Host de OpenCode (acepta esfuerzo de razonamiento). */
  private static final String OPENCODE_HOST = "opencode.ai";
  /** Identificación del cliente ante el proveedor. */
  private static final String USER_AGENT = "tpi-llm/1.0";
  /** Familia de modelos que acepta el esfuerzo de razonamiento. */
  private static final String GPT_OSS = "gpt-oss";
  /** Familia de modelos que acepta el esfuerzo de razonamiento, incluido "none". */
  private static final String DEEPSEEK = "deepseek";
  /** Type and key of a function tool. */
  private static final String FUNCTION = "function";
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
    return create(baseUrl, apiKey, invocation, format, false);
  }

  // Same request, optionally as an SSE stream with usage, from the base URL,
  // the bearer secret, the call to translate and an output schema (or null).
  HttpRequest create(String baseUrl, String apiKey, ProviderInvocation invocation, ResponseFormat format,
      boolean stream) throws JsonProcessingException {
    InferenceSettings settings = invocation.settings();
    var payload = json.createObjectNode();
    payload.put("model", invocation.modelId());
    payload.put("max_tokens", settings.maxOutputTokens());
    addMessages(payload, invocation);
    if (!invocation.tools().isEmpty()) {
      addTools(payload, invocation.tools());
    }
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
    String host = OpenAiModelCatalog.host(baseUrl);
    // OpenAI routes its prompt cache by this key; other compatible hosts may
    // reject an unknown field, so they never get it.
    if (OPENAI_HOST.equals(host) && invocation.promptCacheKey() != null) {
      payload.put("prompt_cache_key", invocation.promptCacheKey());
    }
    boolean openRouter = OPENROUTER_HOST.equals(host);
    if (openRouter) {
      payload.putObject("provider").put("sort", "latency");
    }
    // Solo gpt-oss y deepseek aceptan el parámetro: Groq rechaza el pedido
    // entero si otro modelo (por ejemplo qwen) lo recibe. El gateway de
    // OpenCode sí lo acepta para todos sus modelos.
    if (settings.reasoningEffort() != null
        && (acceptsReasoningEffort(invocation.modelId()) || OPENCODE_HOST.equals(host))) {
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
    addDelivery(payload, invocation, stream, OPENAI_HOST.equals(host));
    return HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
        .timeout(invocation.effectiveTimeout())
        .header("Authorization", "Bearer " + apiKey)
        .header("Content-Type", "application/json")
        .header("User-Agent", USER_AGENT)
        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)))
        .build();
  }

  private static boolean acceptsReasoningEffort(String modelId) {
    return modelId.contains(GPT_OSS) || modelId.contains(DEEPSEEK);
  }

  // Key de alumno: sin guardar, pero solo donde `store` está documentado
  // (OpenAI oficial): otro host puede rechazar el campo o ignorarlo.
  // Stream: pide el uso.
  private static void addDelivery(ObjectNode payload, ProviderInvocation invocation, boolean stream,
      boolean storeDocumented) {
    if (invocation.forbidProviderStorage() && storeDocumented) {
      payload.put("store", false);
    }
    if (stream) {
      payload.put("stream", true);
      payload.putObject("stream_options").put("include_usage", true);
    }
  }

  private static void addMessages(ObjectNode payload, ProviderInvocation invocation) {
    var messages = payload.putArray("messages");
    if (invocation.messages() == null) {
      messages.addObject().put(ROLE, "user").put(CONTENT, invocation.prompt());
      return;
    }
    for (ChatMessage message : invocation.messages()) {
      switch (message.role()) {
        case TOOL -> addToolResults(messages, message);
        case ASSISTANT -> addAssistant(messages, message);
        default -> messages.addObject().put(ROLE, message.role().name().toLowerCase(Locale.ROOT))
            .put(CONTENT, message.text());
      }
    }
  }

  private static void addToolResults(ArrayNode messages, ChatMessage message) {
    for (ContentBlock block : message.content()) {
      if (block instanceof ContentBlock.ToolResult result) {
        messages.addObject().put(ROLE, "tool").put("tool_call_id", result.toolCallId())
            .put(CONTENT, result.content());
      }
    }
  }

  private static void addAssistant(ArrayNode messages, ChatMessage message) {
    ObjectNode node = messages.addObject().put(ROLE, "assistant");
    var calls = message.toolCalls();
    if (calls.isEmpty()) {
      node.put(CONTENT, message.text());
      return;
    }
    String text = message.text();
    if (text.isBlank()) {
      node.putNull(CONTENT);
    } else {
      node.put(CONTENT, text);
    }
    ArrayNode array = node.putArray("tool_calls");
    for (ToolCall call : calls) {
      ObjectNode function = array.addObject().put("id", call.id()).put("type", FUNCTION)
          .putObject(FUNCTION);
      function.put("name", call.name()).put("arguments", call.argumentsJson());
    }
  }

  private void addTools(ObjectNode payload, List<ToolDefinition> tools) throws JsonProcessingException {
    ArrayNode array = payload.putArray("tools");
    // Explicit, so a host that defaults to "none" or to prose still answers with
    // a structured call. The invocation carries no other choice today.
    payload.put("tool_choice", "auto");
    for (ToolDefinition tool : tools) {
      ObjectNode function = array.addObject().put("type", FUNCTION).putObject(FUNCTION);
      function.put("name", tool.name());
      if (tool.description() != null) {
        function.put("description", tool.description());
      }
      function.set("parameters", json.readTree(tool.parametersJsonSchema()));
    }
  }
}
