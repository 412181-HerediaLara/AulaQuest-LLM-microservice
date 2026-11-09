package ar.edu.utn.frc.tup.piv.llm.provider.anthropic;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Builds the Messages API payload: system out of band, user and assistant turns with native roles. */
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
    if (stream) {
      payload.put("stream", true);
    }
    return payload;
  }

  private void addConversation(ObjectNode payload, ProviderInvocation invocation) {
    String system = invocation.systemText();
    if (!system.isBlank()) {
      ArrayNode blocks = payload.putArray("system");
      blocks.addObject().put(TYPE, TEXT).put(TEXT, system);
    }
    ArrayNode messages = payload.putArray("messages");
    for (ChatMessage turn : invocation.turns()) {
      messages.addObject().put(ROLE, turn.role() == ChatMessage.Role.ASSISTANT ? "assistant" : USER)
          .put(CONTENT, turn.text());
    }
  }
}
