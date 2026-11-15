package ar.edu.utn.frc.tup.piv.llm.provider.codex;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply.FinishReason;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ReplyAssembler;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.SseStreaming;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;

/** Reads the server-sent events of a streamed Responses call. */
final class ChatGptCodexStreamParser implements SseStreaming.EventParser {
  /** Event that carries a fragment of visible text. */
  private static final String TEXT_DELTA = "response.output_text.delta";
  /** Event that carries a finished output item. */
  private static final String ITEM_DONE = "response.output_item.done";
  /** Event that closes a successful response. */
  private static final String EVENT_COMPLETED = "response.completed";
  /** Event that closes a response cut by a length limit. */
  private static final String EVENT_INCOMPLETE = "response.incomplete";
  /** Event that closes a failed response. */
  private static final String FAILED = "response.failed";
  /** Event that reports a stream error. */
  private static final String EVENT_ERROR = "error";
  /** Marker of the end of the stream. */
  private static final String DONE = "[DONE]";
  /** Item type of a tool call. */
  private static final String FUNCTION_CALL = "function_call";
  /** Reason of an incomplete response cut by the output token cap. */
  private static final String MAX_OUTPUT_TOKENS = "max_output_tokens";

  /** JSON reader of the event payloads. */
  private final ObjectMapper json;

  /** @param jsonParam JSON reader */
  ChatGptCodexStreamParser(ObjectMapper jsonParam) {
    this.json = jsonParam;
  }

  @Override
  public void parse(String event, String data, ReplyAssembler out) throws IOException {
    if (data == null || data.isBlank() || DONE.equals(data.strip())) {
      return;
    }
    JsonNode node = json.readTree(data);
    String type = type(node, event);
    if (TEXT_DELTA.equals(type)) {
      out.text(node.path("delta").asText());
    } else if (ITEM_DONE.equals(type)) {
      itemDone(node.path("item"), out);
    } else if (EVENT_COMPLETED.equals(type)) {
      completed(node.path("response"), out);
    } else if (EVENT_INCOMPLETE.equals(type)) {
      incomplete(node.path("response"), out);
    } else if (FAILED.equals(type)) {
      throw ChatGptCodexFailureMapper.streamFailure(error(node));
    } else if (EVENT_ERROR.equals(type)) {
      throw ChatGptCodexFailureMapper.streamFailure(error(node));
    }
  }

  private static String type(JsonNode node, String event) {
    String declared = node.path("type").asText("");
    return declared.isBlank() && event != null ? event : declared;
  }

  private static void itemDone(JsonNode item, ReplyAssembler out) {
    if (!FUNCTION_CALL.equals(item.path("type").asText())) {
      return;
    }
    String id = text(item, "call_id");
    if (id == null) {
      id = text(item, "id");
    }
    out.toolComplete(id, text(item, "name"), text(item, "arguments"));
  }

  private static void completed(JsonNode response, ReplyAssembler out) {
    usage(response.path("usage"), out);
    out.finish(FinishReason.STOP);
  }

  private static void incomplete(JsonNode response, ReplyAssembler out) {
    usage(response.path("usage"), out);
    boolean length = MAX_OUTPUT_TOKENS.equals(response.path("incomplete_details").path("reason").asText());
    out.finish(length ? FinishReason.LENGTH : FinishReason.STOP);
  }

  private static void usage(JsonNode usage, ReplyAssembler out) {
    if (!usage.isObject()) {
      return;
    }
    out.usage(token(usage, "input_tokens"), token(usage, "output_tokens"),
        token(usage.path("output_tokens_details"), "reasoning_tokens"),
        token(usage.path("input_tokens_details"), "cached_tokens"), null);
  }

  private static JsonNode error(JsonNode node) {
    JsonNode nested = node.path("error");
    if (nested.isObject()) {
      return nested;
    }
    JsonNode responseError = node.path("response").path("error");
    return responseError.isObject() ? responseError : node;
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node.path(field);
    return value.isTextual() ? value.asText() : null;
  }

  private static Integer token(JsonNode node, String field) {
    JsonNode value = node.path(field);
    return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
  }
}
