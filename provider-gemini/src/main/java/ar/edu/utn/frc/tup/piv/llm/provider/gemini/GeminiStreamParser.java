package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply.FinishReason;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ReplyAssembler;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.SseStreaming;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;

/** Reads {@code streamGenerateContent?alt=sse} chunks: each one is a partial
 * GenerateContentResponse. */
final class GeminiStreamParser implements SseStreaming.EventParser {
  /** Finish reasons with which Gemini blocks the candidate. */
  private static final Set<String> BLOCKING_REASONS = Set.of("SAFETY", "RECITATION");

  /** JSON reader. */
  private final ObjectMapper json;
  /** Number of calls received, to number them. */
  private int calls;
  /** Prefix of the ids of the calls of this reply. */
  private final String idPrefix = GeminiCallIds.prefix();

  /** Memory of the thought signatures of the calls. */
  private final GeminiThoughtSignatures signatures;

  GeminiStreamParser(ObjectMapper jsonParam, GeminiThoughtSignatures signaturesParam) {
    this.json = jsonParam;
    this.signatures = signaturesParam;
  }

  @Override
  public void parse(String event, String data, ReplyAssembler out) throws IOException {
    JsonNode chunk = json.readTree(data);
    if (chunk.hasNonNull("error")) {
      throw new ProviderException("PROVIDER_STREAM_ERROR", "Gemini interrumpió la respuesta", null,
          ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
    }
    if (chunk.path("promptFeedback").hasNonNull("blockReason")) {
      throw blocked();
    }
    out.fingerprint(chunk.path("modelVersion").asText(null));
    JsonNode candidate = chunk.path("candidates").path(0);
    for (JsonNode part : candidate.path("content").path("parts")) {
      read(part, out);
    }
    String reason = candidate.path("finishReason").asText(null);
    if (reason != null && !reason.isBlank()) {
      String upper = reason.toUpperCase(Locale.ROOT);
      if (BLOCKING_REASONS.contains(upper)) {
        throw blocked();
      }
      out.finish("MAX_TOKENS".equals(upper) ? FinishReason.LENGTH
          : "STOP".equals(upper) ? FinishReason.STOP : FinishReason.UNKNOWN);
    }
    usage(chunk.path("usageMetadata"), out);
  }

  @Override
  public void complete(ReplyAssembler out) {
    if (!out.hasContent() && out.finishReason() != FinishReason.LENGTH) {
      throw new ProviderException("EMPTY_RESPONSE", "Gemini no devolvió texto", null,
          ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
    }
  }

  private void read(JsonNode part, ReplyAssembler out) {
    JsonNode call = part.path("functionCall");
    if (call.isObject()) {
      String id = call.hasNonNull("id") ? call.path("id").asText() : idPrefix + calls;
      calls++;
      // Gemini 3+ firma la llamada: se guarda para reenviarla en el historial.
      signatures.remember(id, part.path("thoughtSignature").asText(null));
      out.toolComplete(id, call.path("name").asText(null),
          call.path("args").isMissingNode() ? null : call.path("args").toString());
    } else if (!part.path("thought").asBoolean(false) && part.hasNonNull("text")) {
      out.text(part.path("text").asText());
    }
  }

  // Gemini bills reasoning as output but does not include it in
  // candidatesTokenCount.
  private static void usage(JsonNode usage, ReplyAssembler out) {
    if (!usage.isObject()) {
      return;
    }
    Integer reasoning = token(usage, "thoughtsTokenCount");
    Integer candidates = token(usage, "candidatesTokenCount");
    Integer output = candidates;
    if (reasoning != null) {
      output = (candidates == null ? 0 : candidates) + reasoning;
    }
    out.usage(token(usage, "promptTokenCount"), output, reasoning, token(usage, "cachedContentTokenCount"), null);
  }

  private static ProviderException blocked() {
    return new ProviderException("CONTENT_BLOCKED", "Gemini bloqueó la respuesta", null,
        ProviderFailure.of(ProviderFailureCategory.INVALID_REQUEST));
  }

  private static Integer token(JsonNode usage, String field) {
    JsonNode value = usage.path(field);
    return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
  }
}
