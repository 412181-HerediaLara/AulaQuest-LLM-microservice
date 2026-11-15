package ar.edu.utn.frc.tup.piv.llm.provider.codex;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ContentBlock;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.List;

/** Builds the streamed Responses request of the ChatGpt Codex integration. */
final class ChatGptCodexRequestFactory {
  /** Field that carries the model. */
  private static final String MODEL = "model";
  /** Field that carries the system instructions. */
  private static final String INSTRUCTIONS_FIELD = "instructions";
  /** Field that carries the conversation items. */
  private static final String INPUT = "input";
  /** Field that carries the tool definitions. */
  private static final String TOOLS = "tools";
  /** Field that carries the type of an item or content part. */
  private static final String TYPE = "type";
  /** Field that carries the role of a message item. */
  private static final String ROLE = "role";
  /** Field that carries the content parts of a message item. */
  private static final String CONTENT = "content";
  /** Field that carries visible text. */
  private static final String TEXT = "text";
  /** Field that carries the identifier a tool result answers. */
  private static final String CALL_ID = "call_id";
  /** Field that carries a tool name. */
  private static final String NAME = "name";
  /** Field that carries the JSON arguments of a tool call. */
  private static final String ARGUMENTS = "arguments";
  /** Field that carries a tool result. */
  private static final String OUTPUT = "output";
  /** Fields that must not store the exchange. */
  private static final String STORE = "store";
  /** Field that asks for a stream. */
  private static final String STREAM = "stream";
  /** Field that groups calls sharing a prompt prefix. */
  private static final String PROMPT_CACHE_KEY = "prompt_cache_key";
  /** Type of the content part with text written by the user. */
  private static final String INPUT_TEXT = "input_text";
  /** Type of the content part with text written by the model. */
  private static final String OUTPUT_TEXT = "output_text";
  /** Type of a tool call item. */
  private static final String FUNCTION_CALL = "function_call";
  /** Type of a tool result item. */
  private static final String FUNCTION_CALL_OUTPUT = "function_call_output";
  /** Type of a tool definition. */
  private static final String FUNCTION = "function";
  /** Role of a user item. */
  private static final String USER = "user";
  /** Role of an assistant item. */
  private static final String ASSISTANT = "assistant";
  /** Base URL used when the credential carries none. */
  static final String DEFAULT_BASE_URL = "https://chatgpt.com/backend-api/codex";
  /** Originator used when the credential carries none. */
  static final String DEFAULT_ORIGINATOR = "tpi-llm";
  /** Instructions used when the conversation has no system message. */
  static final String NEUTRAL_INSTRUCTIONS = "You are a helpful assistant.";
  /** Path of the responses endpoint. */
  private static final String RESPONSES_PATH = "/responses";
  /** Header that authenticates the call. */
  private static final String AUTHORIZATION = "Authorization";
  /** Header that identifies the ChatGPT account. */
  private static final String ACCOUNT_HEADER = "ChatGPT-Account-ID";
  /** Header that identifies the integration. */
  private static final String ORIGINATOR_HEADER = "originator";
  /** Header that carries the residency of the account. */
  private static final String RESIDENCY_HEADER = "x-openai-internal-codex-residency";
  /** Header that asks for the event stream. */
  private static final String ACCEPT = "Accept";
  /** Value of the accepted content type. */
  private static final String EVENT_STREAM = "text/event-stream";
  /** Header that declares the body format. */
  private static final String CONTENT_TYPE = "Content-Type";
  /** Value of the body content type. */
  private static final String JSON_CONTENT = "application/json";
  /** Prefix of the bearer credential. */
  private static final String BEARER = "Bearer ";
  /** Suffix of a base URL that already points to the responses endpoint. */
  private static final String TRAILING_SLASHES = "/+$";

  /** JSON serializer of the request body. */
  private final ObjectMapper json;

  /** @param jsonParam JSON serializer */
  ChatGptCodexRequestFactory(ObjectMapper jsonParam) {
    this.json = jsonParam;
  }

  /** @param credential credential with the account token and account id
   * @param invocation the call to translate
   * @param timeout deadline of the HTTP call
   * @return the streaming request
   * @throws JsonProcessingException if the body cannot be serialized */
  HttpRequest create(ProviderCredentialMaterial credential, ProviderInvocation invocation, Duration timeout)
      throws JsonProcessingException {
    HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(endpoint(credential)))
        .timeout(timeout)
        .header(AUTHORIZATION, BEARER + credential.secret(ChatGptCodexProviderAdapter.ACCESS_TOKEN))
        .header(ACCOUNT_HEADER, credential.secret(ChatGptCodexProviderAdapter.ACCOUNT_ID))
        .header(ORIGINATOR_HEADER, originator(credential))
        .header(ACCEPT, EVENT_STREAM)
        .header(CONTENT_TYPE, JSON_CONTENT);
    String residency = CodexJwtClaims.residency(credential.secret(ChatGptCodexProviderAdapter.ACCESS_TOKEN));
    if (residency != null) {
      builder.header(RESIDENCY_HEADER, residency);
    }
    return builder.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload(invocation))))
        .build();
  }

  private ObjectNode payload(ProviderInvocation invocation) throws JsonProcessingException {
    ObjectNode payload = json.createObjectNode();
    payload.put(MODEL, invocation.modelId());
    payload.put(INSTRUCTIONS_FIELD, instructions(invocation));
    addInput(payload.putArray(INPUT), invocation);
    if (!invocation.tools().isEmpty()) {
      addTools(payload.putArray(TOOLS), invocation.tools());
    }
    payload.put(STORE, false);
    payload.put(STREAM, true);
    if (invocation.promptCacheKey() != null && !invocation.promptCacheKey().isBlank()) {
      payload.put(PROMPT_CACHE_KEY, invocation.promptCacheKey());
    }
    return payload;
  }

  private static String instructions(ProviderInvocation invocation) {
    String system = invocation.systemText();
    return system.isBlank() ? NEUTRAL_INSTRUCTIONS : system;
  }

  private static void addInput(ArrayNode input, ProviderInvocation invocation) {
    if (invocation.messages() == null) {
      addUserText(input, invocation.prompt());
      return;
    }
    for (ChatMessage message : invocation.turns()) {
      switch (message.role()) {
        case USER -> addUser(input, message);
        case ASSISTANT -> addAssistant(input, message);
        case TOOL -> addToolResults(input, message);
        default -> {
          // The system instructions travel out of band in `instructions`.
        }
      }
    }
  }

  private static void addUser(ArrayNode input, ChatMessage message) {
    ObjectNode item = input.addObject().put(ROLE, USER);
    ArrayNode content = item.putArray(CONTENT);
    for (ContentBlock block : message.content()) {
      if (block instanceof ContentBlock.Text text) {
        content.addObject().put(TYPE, INPUT_TEXT).put(TEXT, text.text());
      }
    }
  }

  private static void addUserText(ArrayNode input, String text) {
    input.addObject().put(ROLE, USER).putArray(CONTENT)
        .addObject().put(TYPE, INPUT_TEXT).put(TEXT, text);
  }

  private static void addAssistant(ArrayNode input, ChatMessage message) {
    String text = message.text();
    if (!text.isBlank()) {
      input.addObject().put(ROLE, ASSISTANT).putArray(CONTENT)
          .addObject().put(TYPE, OUTPUT_TEXT).put(TEXT, text);
    }
    for (ToolCall call : message.toolCalls()) {
      input.addObject().put(TYPE, FUNCTION_CALL).put(CALL_ID, call.id())
          .put(NAME, call.name()).put(ARGUMENTS, call.argumentsJson());
    }
  }

  private static void addToolResults(ArrayNode input, ChatMessage message) {
    for (ContentBlock block : message.content()) {
      if (block instanceof ContentBlock.ToolResult result) {
        input.addObject().put(TYPE, FUNCTION_CALL_OUTPUT).put(CALL_ID, result.toolCallId())
            .put(OUTPUT, result.content());
      }
    }
  }

  private void addTools(ArrayNode tools, List<ToolDefinition> definitions) throws JsonProcessingException {
    for (ToolDefinition tool : definitions) {
      ObjectNode item = tools.addObject().put(TYPE, FUNCTION).put(NAME, tool.name());
      if (tool.description() != null) {
        item.put("description", tool.description());
      }
      item.set("parameters", json.readTree(tool.parametersJsonSchema()));
    }
  }

  private static String originator(ProviderCredentialMaterial credential) {
    String value = credential.configuration(ChatGptCodexProviderAdapter.ORIGINATOR);
    return value == null || value.isBlank() ? DEFAULT_ORIGINATOR : value.trim();
  }

  private static String endpoint(ProviderCredentialMaterial credential) {
    String value = credential.configuration(ChatGptCodexProviderAdapter.BASE_URL);
    String base = value == null || value.isBlank() ? DEFAULT_BASE_URL : value.trim();
    base = base.replaceFirst(TRAILING_SLASHES, "");
    return base.endsWith(RESPONSES_PATH) ? base : base + RESPONSES_PATH;
  }
}
