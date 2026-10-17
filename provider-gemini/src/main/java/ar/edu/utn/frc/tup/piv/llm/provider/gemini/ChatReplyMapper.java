package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.databind.JsonNode;

/** Mapea evidencia HTTP sin convertir tokens ausentes en consumo conocido. */
final class ChatReplyMapper {
  private ChatReplyMapper() { }

  static ProviderReply map(JsonNode response) {
    String text = response.path("candidates").path(0).path("content").path("parts")
        .findValuesAsText("text").stream().collect(java.util.stream.Collectors.joining());
    JsonNode usage = response.path("usageMetadata");
    Integer input = reportedToken(usage, "promptTokenCount");
    Integer output = reportedToken(usage, "candidatesTokenCount");
    String fingerprint = normalized(response.path("modelVersion").asText(null));
    return new ProviderReply(text, input == null ? 0 : input, output == null ? 0 : output,
        fingerprint, new ProviderReply.ReportedUsage(input, output));
  }

  private static Integer reportedToken(JsonNode usage, String field) {
    JsonNode value = usage.path(field);
    return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
  }

  private static String normalized(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
