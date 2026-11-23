package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply.FinishReason;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/** Mapea evidencia HTTP sin convertir tokens ausentes en consumo conocido. */
final class ChatReplyMapper {
  private ChatReplyMapper() { }

  static ProviderReply map(JsonNode response) {
    return map(response, null);
  }

  /** @param response chat-completions body
   * @param normalizer recovers tool calls leaked as text, or {@code null} to
   *     leave the content untouched
   * @return the reply; markup that cannot be recovered raises
   *     {@code TOOL_CALL_MARKUP_UNPARSED} instead of reaching the user */
  static ProviderReply map(JsonNode response, ToolCallNormalizer normalizer) {
    JsonNode choice = response.path("choices").path(0);
    String text = choice.path("message").path("content").asText("");
    JsonNode usage = response.path("usage");
    Integer input = reportedToken(usage, "prompt_tokens");
    Integer output = reportedToken(usage, "completion_tokens");
    List<ToolCall> calls = new ArrayList<>();
    for (JsonNode call : choice.path("message").path("tool_calls")) {
      JsonNode function = call.path("function");
      calls.add(new ToolCall(call.path("id").asText(null), function.path("name").asText(null),
          function.path("arguments").asText(null)));
    }
    String finish = normalized(choice.path("finish_reason").asText(null));
    FinishReason reason = finishReason(finish);
    if (!calls.isEmpty() && normalizer != null && normalizer.active()) {
      // Native calls win, as in the stream: markup that repeats them is dropped, never
      // shown or executed twice.
      int marker = ToolCallMarkupParser.markerStart(text);
      if (marker >= 0) {
        text = text.substring(0, marker).stripTrailing();
      }
    } else if (normalizer != null && normalizer.active()) {
      var recovered = normalizer.normalize(text);
      if (!recovered.calls().isEmpty()) {
        text = recovered.prose();
        calls.addAll(recovered.calls());
        reason = FinishReason.TOOL_USE;
      }
    }
    String fingerprint = normalized(response.path("system_fingerprint").asText(null));
    return new ProviderReply(text, input == null ? 0 : input, output == null ? 0 : output,
        fingerprint, new ProviderReply.ReportedUsage(input, output, null,
            cachedTokens(usage), null),
        reason, calls);
  }

  static FinishReason finishReason(String reason) {
    if (reason == null) {
      return FinishReason.UNKNOWN;
    }
    return switch (reason) {
      case "stop" -> FinishReason.STOP;
      case "length" -> FinishReason.LENGTH;
      case "content_filter" -> FinishReason.BLOCKED;
      case "tool_calls" -> FinishReason.TOOL_USE;
      default -> FinishReason.UNKNOWN;
    };
  }

  /** @param usage usage object of a reply or of the last stream chunk
   * @return input tokens served from the prompt cache, or {@code null}: OpenAI,
   *     Groq and OpenRouter report {@code prompt_tokens_details.cached_tokens};
   *     some compatible hosts report {@code cached_tokens} or
   *     {@code prompt_cache_hit_tokens} next to the totals */
  static Integer cachedTokens(JsonNode usage) {
    Integer details = reportedToken(usage.path("prompt_tokens_details"), "cached_tokens");
    if (details != null) {
      return details;
    }
    Integer flat = reportedToken(usage, "cached_tokens");
    return flat != null ? flat : reportedToken(usage, "prompt_cache_hit_tokens");
  }

  private static Integer reportedToken(JsonNode usage, String field) {
    JsonNode value = usage.path(field);
    return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
  }

  private static String normalized(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
