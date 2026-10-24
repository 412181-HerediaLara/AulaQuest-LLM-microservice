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
  /** Motivos de corte con los que Gemini bloquea al candidato. */
  private static final java.util.Set<String> BLOCKED_FINISH_REASONS = java.util.Set.of("SAFETY", "RECITATION");

  private ChatReplyMapper() { }

  static ProviderReply map(JsonNode response) {
    // Solo se pide un candidato: el resto, si llegara, no es la
    // respuesta.
    JsonNode candidate = response.path("candidates").path(0);
    String text = visibleText(candidate);
    JsonNode usage = response.path("usageMetadata");
    Integer input = reportedToken(usage, "promptTokenCount");
    Integer output = reportedToken(usage, "candidatesTokenCount");
    // Un corte por SAFETY/RECITATION puede traer texto parcial: no se
    // entrega truncado.
    if (text.isBlank() || blockedCandidate(candidate)) {
      throw blockedOrEmpty(response, candidate);
    }
    String fingerprint = normalized(response.path("modelVersion").asText(null));
    return new ProviderReply(text, input == null ? 0 : input, output == null ? 0 : output,
        fingerprint, new ProviderReply.ReportedUsage(input, output));
  }

  private static String visibleText(JsonNode candidate) {
    StringBuilder text = new StringBuilder();
    JsonNode parts = candidate.path("content").path("parts");
    if (parts.isArray()) {
      for (JsonNode part : parts) {
        if (!part.path(THOUGHT_FIELD).asBoolean(false) && part.hasNonNull("text")) {
          text.append(part.path("text").asText());
        }
      }
    }
    return text.toString();
  }

  private static boolean blockedCandidate(JsonNode candidate) {
    String finishReason = normalized(candidate.path("finishReason").asText(null));
    return finishReason != null && BLOCKED_FINISH_REASONS.contains(finishReason.toUpperCase(java.util.Locale.ROOT));
  }

  private static ProviderException blockedOrEmpty(JsonNode response, JsonNode candidate) {
    String blockReason = normalized(response.path("promptFeedback").path("blockReason").asText(null));
    if (blockReason != null || blockedCandidate(candidate)) {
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
