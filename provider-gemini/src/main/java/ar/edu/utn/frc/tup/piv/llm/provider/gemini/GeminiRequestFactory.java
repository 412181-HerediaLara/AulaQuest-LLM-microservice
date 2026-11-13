package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ContentBlock;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Builds the generateContent payload: system instruction, turns with user and
 * model roles, tools. */
final class GeminiRequestFactory {
  /** Key of the name of a function. */
  private static final String NAME = "name";
  /** Key of the parts of a content. */
  private static final String PARTS = "parts";
  /** Key of a text part. */
  private static final String TEXT = "text";
  /** JSON factory. */
  private final ObjectMapper json;

  /** Memory of the thought signatures of the calls. */
  private final GeminiThoughtSignatures signatures;

  GeminiRequestFactory(ObjectMapper jsonParam, GeminiThoughtSignatures signaturesParam) {
    this.json = jsonParam;
    this.signatures = signaturesParam;
  }

  /** @param invocation the call to translate
   * @param format output schema, or {@code null}
   * @return the request body
   * @throws IOException if a schema or tool arguments are not valid JSON */
  ObjectNode payload(ProviderInvocation invocation, ResponseFormat format) throws IOException {
    InferenceSettings settings = invocation.settings();
    var payload = json.createObjectNode();
    addContents(payload, invocation);
    if (!invocation.tools().isEmpty()) {
      addTools(payload, invocation.tools());
    }
    var generation = payload.putObject("generationConfig");
    generation.put("maxOutputTokens", settings.maxOutputTokens());
    if (settings.temperature() != null) {
      generation.put("temperature", settings.temperature());
    }
    if (settings.topP() != null) {
      generation.put("topP", settings.topP());
    }
    if (settings.topK() != null) {
      generation.put("topK", settings.topK());
    }
    if (settings.seed() != null) {
      generation.put("seed", settings.seed());
    }
    if (settings.structuredJson()) {
      generation.put("responseMimeType", "application/json");
    }
    if (format != null) {
      // responseJsonSchema y no responseSchema: ese es el subconjunto
      // OpenAPI de Google y rechaza additionalProperties.
      generation.put("responseMimeType", "application/json");
      generation.set("responseJsonSchema", withoutSchemaKeyword(json.readTree(format.jsonSchema())));
    }
    // generateContent no tiene campo `store`: mandarlo da 400 (Unknown name "store").
    return payload;
  }

  /** Sends the system text as {@code systemInstruction} and the turns with the
   * roles Gemini knows.
   * @param payload body being built
   * @param invocation the call
   * @throws IOException if tool arguments are not valid JSON */
  private void addContents(ObjectNode payload, ProviderInvocation invocation) throws IOException {
    var contents = payload.putArray("contents");
    if (invocation.messages() == null) {
      contents.addObject().putArray(PARTS).addObject().put(TEXT, invocation.prompt());
      return;
    }
    String system = invocation.systemText();
    if (!system.isBlank()) {
      payload.putObject("systemInstruction").putArray(PARTS).addObject().put(TEXT, system);
    }
    Map<String, String> toolNames = new HashMap<>();
    for (ChatMessage turn : invocation.turns()) {
      turn.toolCalls().forEach(call -> toolNames.put(call.id(), call.name()));
      var content = contents.addObject();
      content.put("role", turn.role() == ChatMessage.Role.ASSISTANT ? "model" : "user");
      var parts = content.putArray(PARTS);
      for (ContentBlock block : turn.content()) {
        addPart(parts, block, toolNames);
      }
    }
  }

  private void addPart(ArrayNode parts, ContentBlock block,
      Map<String, String> toolNames) throws IOException {
    switch (block) {
      case ContentBlock.Text text -> parts.addObject().put(TEXT, text.text());
      case ContentBlock.ToolUse use -> {
        var part = parts.addObject();
        // Gemini 3 exige la firma de razonamiento junto al functionCall (hermana,
        // no dentro). Si no se conoce (reinicio, otra instancia) se usa el valor
        // de reemplazo que Google documenta para historiales sin firma.
        part.put("thoughtSignature", signatures.lookupOrFallback(use.call().id()));
        var call = part.putObject("functionCall");
        call.put(NAME, use.call().name());
        call.set("args", json.readTree(use.call().argumentsJson()));
      }
      case ContentBlock.ToolResult result -> {
        var response = parts.addObject().putObject("functionResponse");
        response.put(NAME, toolNames.getOrDefault(result.toolCallId(), result.toolCallId()));
        response.putObject("response").put(result.error() ? "error" : "output", result.content());
      }
    }
  }

  private void addTools(ObjectNode payload, List<ToolDefinition> tools) throws IOException {
    var declarations = payload.putArray("tools").addObject().putArray("functionDeclarations");
    for (ToolDefinition tool : tools) {
      var declaration = declarations.addObject().put(NAME, tool.name());
      if (tool.description() != null) {
        declaration.put("description", tool.description());
      }
      declaration.set("parametersJsonSchema", withoutSchemaKeyword(json.readTree(tool.parametersJsonSchema())));
    }
  }

  /** @param schema esquema parseado del llamador
   * @return el mismo esquema sin la clave {@code $schema}, que Gemini no admite */
  private static JsonNode withoutSchemaKeyword(JsonNode schema) {
    if (schema instanceof ObjectNode object) {
      object.remove("$schema");
    }
    return schema;
  }

}
