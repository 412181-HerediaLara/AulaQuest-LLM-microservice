package ar.edu.utn.frc.tup.piv.llm.provider.anthropic;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply.FinishReason;
import com.fasterxml.jackson.databind.JsonNode;

/** Mapea evidencia HTTP sin convertir tokens ausentes en consumo conocido. */
final class ChatReplyMapper {
  private ChatReplyMapper() { }

  static ProviderReply map(JsonNode response) {
    String text = response.path("content").findValuesAsText("text").stream()
        .collect(java.util.stream.Collectors.joining());
    JsonNode usage = response.path("usage");
    Integer input = reportedToken(usage, "input_tokens");
    Integer output = reportedToken(usage, "output_tokens");
    String fingerprint = normalized(response.path("model").asText(null));
    return new ProviderReply(text, input == null ? 0 : input, output == null ? 0 : output,
        fingerprint, new ProviderReply.ReportedUsage(input, output),
        finishReason(normalized(response.path("stop_reason").asText(null))));
  }

  private static FinishReason finishReason(String reason) {
    if (reason == null) {
      return FinishReason.UNKNOWN;
    }
    return switch (reason) {
      case "end_turn", "stop_sequence" -> FinishReason.STOP;
      case "max_tokens" -> FinishReason.LENGTH;
      case "refusal" -> FinishReason.BLOCKED;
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
