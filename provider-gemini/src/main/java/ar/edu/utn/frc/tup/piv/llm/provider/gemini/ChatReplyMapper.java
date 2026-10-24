package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.databind.JsonNode;

/** Mapea evidencia HTTP sin convertir tokens ausentes en consumo conocido. */
final class ChatReplyMapper {
  /** Campo que marca una parte de razonamiento, no de respuesta visible. */
  private static final String THOUGHT_FIELD = "thought";

  private ChatReplyMapper() { }

  static ProviderReply map(JsonNode response) {
    String text = visibleText(response.path("candidates"));
    JsonNode usage = response.path("usageMetadata");
    Integer input = reportedToken(usage, "promptTokenCount");
    Integer output = reportedToken(usage, "candidatesTokenCount");
    if (text.isBlank()) {
      throw blockedOrEmpty(response);
    }
    String fingerprint = normalized(response.path("modelVersion").asText(null));
    return new ProviderReply(text, input == null ? 0 : input, output == null ? 0 : output,
        fingerprint, new ProviderReply.ReportedUsage(input, output));
  }

  private static String visibleText(JsonNode candidates) {
    StringBuilder text = new StringBuilder();
    if (candidates.isArray()) {
      for (JsonNode candidate : candidates) {
        JsonNode parts = candidate.path("content").path("parts");
        if (!parts.isArray()) {
          continue;
        }
        for (JsonNode part : parts) {
          if (!part.path(THOUGHT_FIELD).asBoolean(false) && part.hasNonNull("text")) {
            text.append(part.path("text").asText());
          }
        }
      }
    }
    return text.toString();
  }

  private static ProviderException blockedOrEmpty(JsonNode response) {
    String blockReason = normalized(response.path("promptFeedback").path("blockReason").asText(null));
    if (blockReason != null) {
      return new ProviderException("CONTENT_BLOCKED", "Gemini bloqueó la respuesta", null,
          ProviderFailure.of(ProviderFailureCategory.INVALID_REQUEST));
    }
    return new ProviderException("EMPTY_RESPONSE", "Gemini no devolvió texto", null,
        ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
  }

  private static Integer reportedToken(JsonNode usage, String field) {
    JsonNode value = usage.path(field);
    return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
  }

  private static String normalized(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
