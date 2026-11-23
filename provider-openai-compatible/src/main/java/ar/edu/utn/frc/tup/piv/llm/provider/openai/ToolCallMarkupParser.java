package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/** Recovers tool calls that a model wrote as text instead of tool_calls.
 * Dialects: DeepSeek DSML, the older DeepSeek tokens and Qwen/Hermes. Only
 * offered tools are accepted; truncated, malformed or unknown markup is
 * UNPARSED so the caller fails the step instead of showing it. */
final class ToolCallMarkupParser {
  /** Dialect label of DeepSeek DSML. */
  static final String DSML = "dsml";
  /** Dialect label of the older DeepSeek token form. */
  static final String DEEPSEEK_TOKENS = "deepseek-tokens";
  /** Dialect label of Qwen/Hermes. */
  static final String HERMES = "hermes";

  /** First bytes of a markup block; the stream holds back text that may
   * still grow into one of them. */
  private static final List<String> MARKERS =
      List.of("<｜DSML｜", "<|DSML|", "<｜tool▁call", "<tool_call>");
  /** Start of the Hermes block. */
  private static final String HERMES_START = "<tool_call>";
  /** Start of the older DeepSeek token block. */
  private static final String TOKENS_START = "<｜tool▁call";
  /** Hex characters kept from a random UUID to build a call id. */
  private static final int ID_LENGTH = 24;

  /** Dialect of DSML. */
  private final MarkupDialect dsml;
  /** Dialect of the older DeepSeek token form. */
  private final MarkupDialect tokens;
  /** Dialect of Qwen/Hermes. */
  private final MarkupDialect hermes;

  ToolCallMarkupParser(ObjectMapper json) {
    this(json, () -> "call_"
        + UUID.randomUUID().toString().replace("-", "").substring(0, ID_LENGTH));
  }

  ToolCallMarkupParser(ObjectMapper json, Supplier<String> ids) {
    this.dsml = new DsmlDialect(json, ids);
    this.tokens = new DeepSeekTokenDialect(json, ids);
    this.hermes = new HermesDialect(json, ids);
  }

  /** @param content text of the model message
   * @return index where tool-call markup starts, or -1 */
  static int markerStart(String content) {
    int best = -1;
    for (String marker : MARKERS) {
      int at = content.indexOf(marker);
      if (at >= 0 && (best < 0 || at < best)) {
        best = at;
      }
    }
    return best;
  }

  /** @param content text received so far
   * @return start of the suffix that could still grow into a marker (hold it
   *     back while streaming), or -1 when the whole text is safe */
  static int partialMarkerStart(String content) {
    int longest = MARKERS.stream().mapToInt(String::length).max().orElse(0);
    for (int i = Math.max(0, content.length() - longest); i < content.length(); i++) {
      String suffix = content.substring(i);
      for (String marker : MARKERS) {
        if (marker.length() > suffix.length() && marker.startsWith(suffix)) {
          return i;
        }
      }
    }
    return -1;
  }

  /** @param content text of the model message, possibly null
   * @param offeredTools names of the tools sent in the request
   * @return the outcome, the prose to keep and the recovered calls */
  Result parse(String content, Set<String> offeredTools) {
    if (content == null || offeredTools == null || offeredTools.isEmpty()) {
      return new Result(Outcome.NONE, content == null ? "" : content, List.of(), null);
    }
    int start = markerStart(content);
    if (start < 0) {
      return new Result(Outcome.NONE, content, List.of(), null);
    }
    String prose = content.substring(0, start).stripTrailing();
    String tail = content.substring(start);
    String dialect = dialectOf(tail);
    List<ToolCall> calls;
    try {
      calls = dialectFor(dialect).parse(tail, offeredTools);
    } catch (JsonProcessingException | IllegalArgumentException invalid) {
      calls = List.of();
    }
    return calls.isEmpty() ? new Result(Outcome.UNPARSED, prose, List.of(), dialect)
        : new Result(Outcome.PARSED, prose, calls, dialect);
  }

  private static String dialectOf(String tail) {
    if (tail.startsWith(HERMES_START)) {
      return HERMES;
    }
    return tail.startsWith(TOKENS_START) ? DEEPSEEK_TOKENS : DSML;
  }

  private MarkupDialect dialectFor(String label) {
    return switch (label) {
      case HERMES -> hermes;
      case DEEPSEEK_TOKENS -> tokens;
      default -> dsml;
    };
  }

  /** What the parser found. */
  enum Outcome {
    /** No tool-call markup, or no tool offered: content is untouched. */
    NONE,
    /** Markup recovered into valid calls. */
    PARSED,
    /** Markup detected but not convertible into valid calls. */
    UNPARSED
  }

  /** Result of {@link #parse}.
   * @param outcome what was found
   * @param prose content before the markup (the input itself for NONE)
   * @param calls recovered calls, empty unless PARSED
   * @param dialect dialect label, or null for NONE */
  record Result(Outcome outcome, String prose, List<ToolCall> calls, String dialect) {
    Result {
      calls = List.copyOf(calls);
    }
  }
}
