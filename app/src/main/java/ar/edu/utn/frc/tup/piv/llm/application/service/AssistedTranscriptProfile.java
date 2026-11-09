package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.TreeSet;

/** What the evaluator needs to know about how the student used the assistant: the highest level seen, the code
 * blocks handed over, the tools asked for, the edits the student kept and the time between first and last turn.
 * Turns without these fields (tutor turns of older attempts) count as plain socratic turns. */
@SuppressWarnings({"PMD.AvoidFieldNameMatchingMethodName", "PMD.CognitiveComplexity", "PMD.CommentSize"})
public final class AssistedTranscriptProfile {
  /** Field with the assistance level of a turn. */
  private static final String ASSISTANCE = "assistance";
  /** Field with the code fragments returned in a turn. */
  private static final String FRAGMENTS = "code_fragments";
  /** Field with the tool calls of a turn. */
  private static final String TOOL_CALLS = "tool_calls";
  /** Field of a tool call that tells whether the student kept the edit. */
  private static final String KEPT = "kept";
  /** Key of the evaluator context that carries the profile. */
  public static final String CONTEXT_KEY = "assisted_usage";
  /** Field with the instant of a turn. */
  private static final String AT = "at";

  /** highest. */
  private final Assistance highest;
  /** turns. */
  private final int turns;
  /** code blocks. */
  private final int codeBlocks;
  /** tool calls. */
  private final int toolCalls;
  /** kept edits. */
  private final int keptEdits;
  /** tool names. */
  private final Set<String> toolNames;
  /** span. */
  private final Duration span;

  private AssistedTranscriptProfile(Assistance highestParam, int turnsParam, int codeBlocksParam, int toolCallsParam,
      int keptEditsParam, Set<String> toolNamesParam, Duration spanParam) {
    this.highest = highestParam;
    this.turns = turnsParam;
    this.codeBlocks = codeBlocksParam;
    this.toolCalls = toolCallsParam;
    this.keptEdits = keptEditsParam;
    this.toolNames = toolNamesParam;
    this.span = spanParam;
  }

  /** @param usable turns that can be evaluated, as selected by {@link EvaluableTranscript}
   * @return the profile; an empty transcript gives the socratic level and zeros */
  public static AssistedTranscriptProfile of(JsonNode usable) {
    Assistance highest = Assistance.SOCRATIC_TUTOR;
    int turns = 0;
    int blocks = 0;
    int calls = 0;
    int kept = 0;
    Set<String> names = new TreeSet<>();
    Instant first = null;
    Instant last = null;
    if (usable != null && usable.isArray()) {
      for (JsonNode turn : usable) {
        turns++;
        highest = higher(highest, Assistance.parse(turn.path(ASSISTANCE).asText(null)).orElse(null));
        blocks += turn.path(FRAGMENTS).size();
        for (JsonNode call : turn.path(TOOL_CALLS)) {
          calls++;
          names.add(call.path("name").asText(""));
          kept += call.path(KEPT).asBoolean(false) ? 1 : 0;
        }
        Instant at = instant(turn.path(AT).asText(null));
        first = at != null && (first == null || at.isBefore(first)) ? at : first;
        last = at != null && (last == null || at.isAfter(last)) ? at : last;
      }
    }
    Duration span = first == null ? Duration.ZERO : Duration.between(first, last);
    return new AssistedTranscriptProfile(highest, turns, blocks, calls, kept, names, span);
  }

  private static Assistance higher(Assistance current, Assistance candidate) {
    return candidate != null && candidate.ordinal() > current.ordinal() ? candidate : current;
  }

  private static Instant instant(String text) {
    try {
      return text == null ? null : Instant.parse(text);
    } catch (DateTimeParseException invalid) {
      return null;
    }
  }

  /** @return highest assistance level seen in the transcript */
  public Assistance highestLevel() {
    return highest;
  }

  /** @return evaluable turns */
  public int turns() {
    return turns;
  }

  /** @return code blocks the assistant handed to the student */
  public int codeBlocksReturned() {
    return codeBlocks;
  }

  /** @return tool calls the assistant asked for */
  public int toolCalls() {
    return toolCalls;
  }

  /** @return edits proposed by a tool that the student kept */
  public int keptEdits() {
    return keptEdits;
  }

  /** @return distinct tool names, sorted */
  public Set<String> toolNames() {
    return Set.copyOf(toolNames);
  }

  /** @return time between the first and the last timed turn */
  public Duration span() {
    return span;
  }

  /** @return the profile as evaluator context (snake_case keys), or an empty object when the student never
   *     used more than the socratic tutor, so tutor-only prompts stay as they were */
  public ObjectNode asContext() {
    ObjectNode context = JsonNodeFactory.instance.objectNode();
    if (!usedCodeAssistance()) {
      return context;
    }
    ObjectNode usage = context.putObject(CONTEXT_KEY);
    usage.put("highest_level", highest.name());
    usage.put("turns", turns);
    usage.put("code_blocks_returned", codeBlocks);
    usage.put("tool_calls", toolCalls);
    usage.put("kept_edits", keptEdits);
    usage.put("span_seconds", span.toSeconds());
    var names = usage.putArray("tool_names");
    toolNames.forEach(names::add);
    return context;
  }

  /** @return whether the student used the assistant beyond the socratic tutor */
  public boolean usedCodeAssistance() {
    return highest != Assistance.SOCRATIC_TUTOR;
  }
}
