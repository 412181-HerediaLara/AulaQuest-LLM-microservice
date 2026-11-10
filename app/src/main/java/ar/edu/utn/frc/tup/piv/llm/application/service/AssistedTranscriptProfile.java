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

// How the student used the assistant, read from the optional fields Tema 05
// puts on each ATTEMPT_CLOSED turn: `profile` (ask, agent or tutor),
// `returned_blocks` and `actions` (tool_name and the classification Tema 05
// computes on its server from the evidence). Components: highest level seen,
// evaluable turns, code blocks handed over, tool calls, edits the student
// kept, distinct tool names (sorted) and time between first and last turn.
// Turns without these fields (tutor turns, older attempts) count as socratic.
public record AssistedTranscriptProfile(Assistance highestLevel, int turns, int codeBlocksReturned,
    int toolCalls, int keptEdits, Set<String> toolNames, Duration span) {
  /** Key of the evaluator context that carries the profile. */
  public static final String CONTEXT_KEY = "assisted_usage";
  /** Field with the assistant profile of a turn. */
  private static final String PROFILE = "profile";
  /** Field with the code blocks returned in a turn. */
  private static final String BLOCKS = "returned_blocks";
  /** Field with the actions of an agent turn. */
  private static final String ACTIONS = "actions";
  /** Profile of the agent turns. */
  private static final String AGENT = "agent";
  /** Profile of the ask (ASSISTED) turns. */
  private static final String ASK = "ask";
  /** Classifications of an edit the student kept, as Tema 05 names them. */
  private static final Set<String> KEPT = Set.of("AGENT_APPLIED", "AGENT_APPLIED_THEN_EDITED");

  /** Keeps the tool names immutable. */
  public AssistedTranscriptProfile {
    toolNames = Set.copyOf(toolNames);
  }

  /** @param usable turns that can be evaluated, from {@link EvaluableTranscript}
   * @return the profile; an empty transcript gives the socratic level */
  public static AssistedTranscriptProfile of(JsonNode usable) {
    var tally = new Tally();
    if (usable != null && usable.isArray()) {
      usable.forEach(tally::add);
    }
    return tally.profile();
  }

  /** @param profile assistant profile of a turn, may be {@code null}
   * @return its level; anything else is the socratic tutor */
  static Assistance level(String profile) {
    if (AGENT.equals(profile)) {
      return Assistance.AGENT;
    }
    return ASK.equals(profile) ? Assistance.ASSISTED : Assistance.SOCRATIC_TUTOR;
  }

  /** @return the profile as evaluator context (snake_case keys), or an empty
   *     object when only the socratic tutor was used */
  public ObjectNode asContext() {
    ObjectNode context = JsonNodeFactory.instance.objectNode();
    if (!usedCodeAssistance()) {
      return context;
    }
    ObjectNode usage = context.putObject(CONTEXT_KEY);
    usage.put("highest_level", highestLevel.name());
    usage.put("turns", turns);
    usage.put("code_blocks_returned", codeBlocksReturned);
    usage.put("tool_calls", toolCalls);
    usage.put("kept_edits", keptEdits);
    usage.put("span_seconds", span.toSeconds());
    var names = usage.putArray("tool_names");
    new TreeSet<>(toolNames).forEach(names::add);
    return context;
  }

  /** @return whether the student used more than the socratic tutor */
  public boolean usedCodeAssistance() {
    return highestLevel != Assistance.SOCRATIC_TUTOR;
  }

  /** Counts turn by turn. */
  private static final class Tally {
    /** Highest level so far. */
    private Assistance highest = Assistance.SOCRATIC_TUTOR;
    /** Turns so far. */
    private int turns;
    /** Code blocks so far. */
    private int blocks;
    /** Tool calls so far. */
    private int calls;
    /** Kept edits so far. */
    private int kept;
    /** Tool names so far. */
    private final Set<String> names = new TreeSet<>();
    /** Earliest instant. */
    private Instant first;
    /** Latest instant. */
    private Instant last;

    void add(JsonNode turn) {
      turns++;
      Assistance level = level(turn.path(PROFILE).asText(null));
      highest = level.ordinal() > highest.ordinal() ? level : highest;
      blocks += turn.path(BLOCKS).size();
      for (JsonNode action : turn.path(ACTIONS)) {
        calls++;
        names.add(action.path("tool_name").asText(""));
        kept += KEPT.contains(action.path("classification").asText("")) ? 1 : 0;
      }
      Instant at = instant(turn.path("at").asText(null));
      if (at != null) {
        first = first == null || at.isBefore(first) ? at : first;
        last = last == null || at.isAfter(last) ? at : last;
      }
    }

    AssistedTranscriptProfile profile() {
      Duration span = first == null ? Duration.ZERO : Duration.between(first, last);
      return new AssistedTranscriptProfile(highest, turns, blocks, calls, kept, names, span);
    }

    private static Instant instant(String text) {
      try {
        return text == null ? null : Instant.parse(text);
      } catch (DateTimeParseException invalid) {
        return null;
      }
    }
  }
}
