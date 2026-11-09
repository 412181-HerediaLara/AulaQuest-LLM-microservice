package ar.edu.utn.frc.tup.piv.llm.provider.anthropic;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply.FinishReason;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/** Mapea evidencia HTTP sin convertir tokens ausentes en consumo conocido. */
final class ChatReplyMapper {
  /** Block type and stop reason of a tool request. */
  private static final String TOOL_USE = "tool_use";

  private ChatReplyMapper() { }

  static ProviderReply map(JsonNode response) {
    StringBuilder visible = new StringBuilder();
    List<ToolCall> calls = new ArrayList<>();
    for (JsonNode block : response.path("content")) {
      String type = block.path("type").asText("text");
      if (TOOL_USE.equals(type)) {
        calls.add(new ToolCall(block.path("id").asText(null), block.path("name").asText(null),
            block.path("input").isMissingNode() ? null : block.path("input").toString()));
      } else if (block.hasNonNull("text")) {
        visible.append(block.path("text").asText());
      }
    }
    String text = visible.toString();
    JsonNode usage = response.path("usage");
    Integer fresh = reportedToken(usage, "input_tokens");
    Integer cacheRead = reportedToken(usage, "cache_read_input_tokens");
    Integer cacheWrite = reportedToken(usage, "cache_creation_input_tokens");
    // Cached tokens come apart from input_tokens; the SPI input is the whole prompt.
    Integer input = fresh == null ? null : fresh + (cacheRead == null ? 0 : cacheRead)
        + (cacheWrite == null ? 0 : cacheWrite);
    Integer output = reportedToken(usage, "output_tokens");
    String fingerprint = normalized(response.path("model").asText(null));
    return new ProviderReply(text, input == null ? 0 : input, output == null ? 0 : output,
        fingerprint, new ProviderReply.ReportedUsage(input, output, null, cacheRead, cacheWrite),
        finishReason(normalized(response.path("stop_reason").asText(null))), calls);
  }

  static FinishReason finishReason(String reason) {
    if (reason == null) {
      return FinishReason.UNKNOWN;
    }
    return switch (reason) {
      case "end_turn", "stop_sequence" -> FinishReason.STOP;
      case "max_tokens" -> FinishReason.LENGTH;
      case "refusal" -> FinishReason.BLOCKED;
      case TOOL_USE -> FinishReason.TOOL_USE;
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
