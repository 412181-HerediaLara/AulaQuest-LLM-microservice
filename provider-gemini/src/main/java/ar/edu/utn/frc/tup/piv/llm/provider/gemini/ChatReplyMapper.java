package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply.FinishReason;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Mapea evidencia HTTP sin convertir tokens ausentes en consumo conocido. */
final class ChatReplyMapper {
  /** Campo que marca una parte de razonamiento, no de respuesta visible. */
  private static final String THOUGHT_FIELD = "thought";
  /** Motivos de corte con los que Gemini bloquea al candidato. */
  private static final java.util.Set<String> BLOCKED_FINISH_REASONS = java.util.Set.of("SAFETY", "RECITATION");

  private ChatReplyMapper() { }

  static ProviderReply map(JsonNode response, GeminiThoughtSignatures signatures) {
    // Solo se pide un candidato: el resto, si llegara, no es la
    // respuesta.
    JsonNode candidate = response.path("candidates").path(0);
    String text = visibleText(candidate);
    List<ToolCall> calls = toolCalls(candidate, signatures);
    FinishReason finish = calls.isEmpty() ? finishReason(candidate) : FinishReason.TOOL_USE;
    // Un corte por SAFETY/RECITATION puede traer texto parcial: no se
    // entrega truncado. Un MAX_TOKENS sin texto (todo fue razonamiento)
    // sí sale, como LENGTH, para que se facture y se diagnostique.
    if (blockedCandidate(candidate) || (text.isBlank() && calls.isEmpty() && finish != FinishReason.LENGTH)) {
      throw blockedOrEmpty(response, candidate);
    }
    JsonNode usage = response.path("usageMetadata");
    Integer input = reportedToken(usage, "promptTokenCount");
    Integer reasoning = reportedToken(usage, "thoughtsTokenCount");
    Integer output = billableOutput(reportedToken(usage, "candidatesTokenCount"), reasoning);
    String fingerprint = normalized(response.path("modelVersion").asText(null));
    return new ProviderReply(text, input == null ? 0 : input, output == null ? 0 : output,
        fingerprint, new ProviderReply.ReportedUsage(input, output, reasoning,
            reportedToken(usage, "cachedContentTokenCount"), null), finish, calls);
  }

  // Gemini cobra el razonamiento como salida pero no lo cuenta en
  // candidatesTokenCount: la salida facturable es la suma. Si falta
  // candidatesTokenCount (p. ej. sin texto visible), queda el razonamiento.
  private static Integer billableOutput(Integer candidates, Integer reasoning) {
    if (reasoning == null) {
      return candidates;
    }
    return candidates == null ? reasoning : candidates + reasoning;
  }

  private static FinishReason finishReason(JsonNode candidate) {
    String reason = normalized(candidate.path("finishReason").asText(null));
    if (reason == null) {
      return FinishReason.UNKNOWN;
    }
    return switch (reason.toUpperCase(Locale.ROOT)) {
      case "STOP" -> FinishReason.STOP;
      case "MAX_TOKENS" -> FinishReason.LENGTH;
      default -> FinishReason.UNKNOWN;
    };
  }

  // Gemini returns calls whole and without ids: they are numbered in order
  // under a prefix of their own reply.
  private static List<ToolCall> toolCalls(JsonNode candidate, GeminiThoughtSignatures signatures) {
    List<ToolCall> calls = new ArrayList<>();
    String prefix = GeminiCallIds.prefix();
    for (JsonNode part : candidate.path("content").path("parts")) {
      JsonNode call = part.path("functionCall");
      if (call.isObject()) {
        String id = call.hasNonNull("id") ? call.path("id").asText() : prefix + calls.size();
        // Gemini 3+ firma la llamada: se guarda para reenviarla en el historial.
        signatures.remember(id, part.path("thoughtSignature").asText(null));
        calls.add(new ToolCall(id, call.path("name").asText(null),
            call.path("args").isMissingNode() ? null : call.path("args").toString()));
      }
    }
    return calls;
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
    return finishReason != null && BLOCKED_FINISH_REASONS.contains(finishReason.toUpperCase(Locale.ROOT));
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
