package ar.edu.utn.frc.tup.piv.llm.provider.anthropic;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ContentBlock;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;

/** Builds the Messages API payload: system out of band, user and assistant turns with native roles. */
@SuppressWarnings("PMD.CommentSize")
final class AnthropicRequestFactory {
  /** Role name of a user turn. */
  private static final String USER = "user";
  /** Key of the content of a message. */
  private static final String CONTENT = "content";
  /** Key of the role of a message. */
  private static final String ROLE = "role";
  /** Key of the type of a block. */
  private static final String TYPE = "type";
  /** Block type of plain text. */
  private static final String TEXT = "text";

  /** Key of the cache marker. */
  private static final String CACHE_CONTROL = "cache_control";
  /** The only cache type Anthropic offers. */
  private static final String EPHEMERAL = "ephemeral";

  /** JSON factory. */
  private final ObjectMapper json;

  AnthropicRequestFactory(ObjectMapper jsonParam) {
    this.json = jsonParam;
  }

  /** @param invocation the call to translate
   * @param stream whether the response is requested as a server-sent-event stream
   * @return the request body */
  ObjectNode payload(ProviderInvocation invocation, boolean stream) {
    InferenceSettings settings = invocation.settings();
    ObjectNode payload = json.createObjectNode();
    payload.put("model", invocation.modelId());
    payload.put("max_tokens", settings.maxOutputTokens());
    if (invocation.messages() == null) {
      payload.putArray("messages").addObject().put(ROLE, USER).put(CONTENT, invocation.prompt());
    } else {
      addConversation(payload, invocation);
    }
    if (settings.temperature() != null) {
      payload.put("temperature", settings.temperature());
    }
    if (settings.topP() != null) {
      payload.put("top_p", settings.topP());
    }
    if (settings.topK() != null) {
      payload.put("top_k", settings.topK());
    }
    if (!invocation.tools().isEmpty()) {
      addTools(payload, invocation.tools(), !invocation.systemText().isBlank());
    }
    if (stream) {
      payload.put("stream", true);
    }
    return payload;
  }

  private void addConversation(ObjectNode payload, ProviderInvocation invocation) {
    String system = invocation.systemText();
    if (!system.isBlank()) {
      ArrayNode blocks = payload.putArray("system");
      // The system text and the tools before it are the fixed part of every call.
      blocks.addObject().put(TYPE, TEXT).put(TEXT, system).putObject(CACHE_CONTROL).put(TYPE, EPHEMERAL);
    }
    ArrayNode messages = payload.putArray("messages");
    for (ChatMessage turn : invocation.turns()) {
      addTurn(messages, turn);
    }
  }

  private void addTurn(ArrayNode messages, ChatMessage turn) {
    boolean assistant = turn.role() == ChatMessage.Role.ASSISTANT;
    ObjectNode message = messages.addObject().put(ROLE, assistant ? "assistant" : USER);
    boolean plainText = turn.content().stream().allMatch(ContentBlock.Text.class::isInstance);
    if (plainText) {
      message.put(CONTENT, turn.text());
      return;
    }
    ArrayNode blocks = message.putArray(CONTENT);
    for (ContentBlock block : turn.content()) {
      switch (block) {
        case ContentBlock.Text text -> blocks.addObject().put(TYPE, TEXT).put(TEXT, text.text());
        case ContentBlock.ToolUse use -> addToolUse(blocks, use.call());
        case ContentBlock.ToolResult result -> {
          ObjectNode node = blocks.addObject().put(TYPE, "tool_result")
              .put("tool_use_id", result.toolCallId()).put(CONTENT, result.content());
          if (result.error()) {
            node.put("is_error", true);
          }
        }
      }
    }
  }

  private void addToolUse(ArrayNode blocks, ToolCall call) {
    ObjectNode node = blocks.addObject().put(TYPE, "tool_use").put("id", call.id()).put("name", call.name());
    node.set("input", parse(call.argumentsJson()));
  }

  private void addTools(ObjectNode payload, List<ToolDefinition> tools, boolean hasSystem) {
    ArrayNode array = payload.putArray("tools");
    for (int index = 0; index < tools.size(); index++) {
      ToolDefinition tool = tools.get(index);
      ObjectNode node = array.addObject().put("name", tool.name());
      if (tool.description() != null) {
        node.put("description", tool.description());
      }
      node.set("input_schema", parse(tool.parametersJsonSchema()));
      if (!hasSystem && index == tools.size() - 1) {
        node.putObject(CACHE_CONTROL).put(TYPE, EPHEMERAL);
      }
    }
  }

  private JsonNode parse(String text) {
    try {
      return json.readTree(text);
    } catch (JsonProcessingException exception) {
      throw new IllegalArgumentException("Tool JSON is not valid", exception);
    }
  }
}
