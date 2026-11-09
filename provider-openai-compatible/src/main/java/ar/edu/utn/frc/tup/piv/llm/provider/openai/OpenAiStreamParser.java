package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ReplyAssembler;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.SseStreaming;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Reads chat-completions chunks: content deltas, tool_calls deltas, the finish reason and the final usage. */
@SuppressWarnings("PMD.CommentSize")
final class OpenAiStreamParser implements SseStreaming.EventParser {
  /** Marks the end of the stream. */
  private static final String DONE = "[DONE]";

  /** JSON reader. */
  private final ObjectMapper json;

  OpenAiStreamParser(ObjectMapper jsonParam) {
    this.json = jsonParam;
  }

  @Override
  public void parse(String event, String data, ReplyAssembler out) throws Exception {
    if (DONE.equals(data.strip())) {
      return;
    }
    JsonNode chunk = json.readTree(data);
    if (chunk.hasNonNull("error")) {
      throw new ProviderException("PROVIDER_STREAM_ERROR", "El proveedor interrumpió la respuesta", null,
          ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
    }
    out.fingerprint(chunk.path("system_fingerprint").asText(null));
    JsonNode choice = chunk.path("choices").path(0);
    JsonNode delta = choice.path("delta");
    if (delta.hasNonNull("content")) {
      out.text(delta.path("content").asText());
    }
    for (JsonNode call : delta.path("tool_calls")) {
      JsonNode function = call.path("function");
      out.toolDelta(call.path("index").asInt(), call.path("id").asText(null),
          function.path("name").asText(null), function.path("arguments").asText(null));
    }
    if (choice.hasNonNull("finish_reason")) {
      out.finish(ChatReplyMapper.finishReason(choice.path("finish_reason").asText()));
    }
    JsonNode usage = chunk.path("usage");
    if (usage.isObject()) {
      out.usage(token(usage, "prompt_tokens"), token(usage, "completion_tokens"), null,
          token(usage.path("prompt_tokens_details"), "cached_tokens"), null);
    }
  }

  private static Integer token(JsonNode usage, String field) {
    JsonNode value = usage.path(field);
    return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
  }
}
