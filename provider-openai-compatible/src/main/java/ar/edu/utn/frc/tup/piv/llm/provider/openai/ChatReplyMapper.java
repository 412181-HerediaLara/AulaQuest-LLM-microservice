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
    String fingerprint = normalized(response.path("system_fingerprint").asText(null));
    return new ProviderReply(text, input == null ? 0 : input, output == null ? 0 : output,
        fingerprint, new ProviderReply.ReportedUsage(input, output, null,
            reportedToken(usage.path("prompt_tokens_details"), "cached_tokens"), null),
        finishReason(normalized(choice.path("finish_reason").asText(null))), calls);
  }

  private static FinishReason finishReason(String reason) {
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

  private static Integer reportedToken(JsonNode usage, String field) {
    JsonNode value = usage.path(field);
    return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
  }

  private static String normalized(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
