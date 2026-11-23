package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ReplyAssembler;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.SseStreaming;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;

/** Reads chat-completions chunks: content and tool_calls deltas, the finish
 * reason and the final usage.
 *
 * <p>With tools offered, text that starts (or may become) tool-call markup is
 * held back and, at the end of the stream, recovered into tool calls or
 * rejected, so markup is never emitted as a text delta. */
final class OpenAiStreamParser implements SseStreaming.EventParser {
  /** Marks the end of the stream. */
  private static final String DONE = "[DONE]";

  /** JSON reader. */
  private final ObjectMapper json;
  /** Recovers leaked tool calls, or null when none is needed. */
  private final ToolCallNormalizer normalizer;
  /** Text not yet forwarded: a possible marker prefix or the markup itself. */
  private String held = "";
  /** Whether the held text already starts a markup block. */
  private boolean inMarkup;
  /** Whether the provider streamed structured tool calls. */
  private boolean nativeCalls;

  OpenAiStreamParser(ObjectMapper jsonParam) {
    this(jsonParam, null);
  }

  OpenAiStreamParser(ObjectMapper jsonParam, ToolCallNormalizer normalizerParam) {
    this.json = jsonParam;
    this.normalizer = normalizerParam;
  }

  @Override
  public void parse(String event, String data, ReplyAssembler out) throws IOException {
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
      content(delta.path("content").asText(), out);
    }
    for (JsonNode call : delta.path("tool_calls")) {
      nativeCalls = true;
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
          ChatReplyMapper.cachedTokens(usage), null);
    }
  }

  @Override
  public void complete(ReplyAssembler out) {
    if (held.isEmpty()) {
      return;
    }
    String rest = held;
    held = "";
    if (!inMarkup) {
      out.text(rest);
      return;
    }
    if (nativeCalls) {
      // The structured calls win; the duplicate markup is dropped, never shown.
      return;
    }
    for (var call : normalizer.normalize(rest).calls()) {
      out.toolComplete(call.id(), call.name(), call.argumentsJson());
    }
    out.finish(ProviderReply.FinishReason.TOOL_USE);
  }

  private void content(String text, ReplyAssembler out) {
    if (normalizer == null || !normalizer.active()) {
      out.text(text);
      return;
    }
    held += text;
    if (inMarkup) {
      return;
    }
    String all = held;
    int marker = ToolCallMarkupParser.markerStart(all);
    int cut = marker >= 0 ? marker : ToolCallMarkupParser.partialMarkerStart(all);
    inMarkup = marker >= 0;
    out.text(cut < 0 ? all : all.substring(0, cut));
    held = cut < 0 ? "" : all.substring(cut);
  }

  private static Integer token(JsonNode usage, String field) {
    JsonNode value = usage.path(field);
    return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
  }
}
