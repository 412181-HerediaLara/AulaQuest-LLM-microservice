package ar.edu.utn.frc.tup.piv.llm.provider.anthropic;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ReplyAssembler;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.SseStreaming;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Reads the Messages API event stream: message_start, content_block_*, message_delta and error. */
@SuppressWarnings("PMD.CommentSize")
final class AnthropicStreamParser implements SseStreaming.EventParser {
  /** Key of the type of an event or block. */
  private static final String TYPE = "type";
  /** Block type of a tool call. */
  private static final String TOOL_USE = "tool_use";
  /** JSON reader. */
  private final ObjectMapper json;

  AnthropicStreamParser(ObjectMapper jsonParam) {
    this.json = jsonParam;
  }

  @Override
  public void parse(String event, String data, ReplyAssembler out) throws Exception {
    JsonNode node = json.readTree(data);
    switch (node.path(TYPE).asText(event == null ? "" : event)) {
      case "message_start" -> start(node.path("message"), out);
      case "content_block_start" -> blockStart(node, out);
      case "content_block_delta" -> blockDelta(node, out);
      case "content_block_stop" -> out.toolDone(node.path("index").asInt());
      case "message_delta" -> messageDelta(node, out);
      case "error" -> throw failure(node.path("error"));
      default -> {
        // ping and message_stop carry nothing to record
      }
    }
  }

  private static void start(JsonNode message, ReplyAssembler out) {
    out.fingerprint(message.path("model").asText(null));
    JsonNode usage = message.path("usage");
    Integer fresh = token(usage, "input_tokens");
    Integer cacheRead = token(usage, "cache_read_input_tokens");
    Integer cacheWrite = token(usage, "cache_creation_input_tokens");
    // The SPI input is the whole prompt, cached part included.
    Integer input = fresh == null ? null : fresh + (cacheRead == null ? 0 : cacheRead)
        + (cacheWrite == null ? 0 : cacheWrite);
    out.usage(input, token(usage, "output_tokens"), null, cacheRead, cacheWrite);
  }

  private static void blockStart(JsonNode node, ReplyAssembler out) {
    JsonNode block = node.path("content_block");
    if (TOOL_USE.equals(block.path(TYPE).asText())) {
      out.toolDelta(node.path("index").asInt(), block.path("id").asText(null),
          block.path("name").asText(null), null);
    }
  }

  private static void blockDelta(JsonNode node, ReplyAssembler out) {
    JsonNode delta = node.path("delta");
    switch (delta.path(TYPE).asText()) {
      case "text_delta" -> out.text(delta.path("text").asText(""));
      case "input_json_delta" -> out.toolDelta(node.path("index").asInt(), null, null,
          delta.path("partial_json").asText(""));
      default -> {
        // thinking and signature deltas are not part of the visible answer
      }
    }
  }

  private static void messageDelta(JsonNode node, ReplyAssembler out) {
    out.finish(ChatReplyMapper.finishReason(node.path("delta").path("stop_reason").asText(null)));
    out.usage(null, token(node.path("usage"), "output_tokens"), null, null, null);
  }

  private static ProviderException failure(JsonNode error) {
    ProviderFailureCategory category = switch (error.path(TYPE).asText()) {
      case "rate_limit_error", "overloaded_error" -> ProviderFailureCategory.CAPACITY_LIMITED;
      case "invalid_request_error" -> ProviderFailureCategory.INVALID_REQUEST;
      case "authentication_error", "permission_error" -> ProviderFailureCategory.ACCESS_DENIED;
      case "not_found_error" -> ProviderFailureCategory.RESOURCE_NOT_FOUND;
      default -> ProviderFailureCategory.PROVIDER_FAILURE;
    };
    return new ProviderException("PROVIDER_STREAM_ERROR", "Anthropic interrumpió la respuesta", null,
        ProviderFailure.of(category));
  }

  private static Integer token(JsonNode usage, String field) {
    JsonNode value = usage.path(field);
    return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
  }
}
