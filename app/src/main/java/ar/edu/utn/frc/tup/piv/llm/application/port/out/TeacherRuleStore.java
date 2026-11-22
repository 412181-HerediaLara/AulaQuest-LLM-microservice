package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Persistence boundary for course-scoped teacher rule governance. */
public interface TeacherRuleStore {
  /** @param organization organization owning the course
   * @param course owning course
   * @param attempt teacher-resolved attempt
   * @return source case, if accessible and resolved */
  Optional<SourceCase> sourceCase(UUID organization, UUID course, UUID attempt);

  /** @param organization organization owning the course
   * @param course owning course
   * @return current approved rules */
  List<CourseEvaluatorRulesPort.FrozenRule> approvedRules(UUID organization, UUID course);

  /** @param organization organization owning the course
   * @param course owning course
   * @return rules in all states */
  List<Rule> list(UUID organization, UUID course);

  /** @param organization organization owning the course
   * @param course owning course
   * @param proposal rule proposal to save
   * @return saved rule */
  Rule saveProposal(UUID organization, UUID course, Rule proposal);

  /** Locks mutations of a course for the current transaction.
   * @param organization organization owning the course
   * @param course owning course */
  void lock(UUID organization, UUID course);

  /** @param organization organization owning the course
   * @param course owning course
   * @param rule identifier
   * @return rule if it belongs to the course */
  Optional<Rule> find(UUID organization, UUID course, UUID rule);

  /** @param organization organization owning the course
   * @param course owning course
   * @param rule rule to update
   * @param command validated decision under the course lock
   * @return updated rule and version */
  Decision decide(UUID organization, UUID course, Rule rule, DecisionCommand command);

  /** @param action decision action
   * @param criterion validated criterion
   * @param retire rules to retire
   * @param actor teacher who decides */
  record DecisionCommand(String action, String criterion, List<UUID> retire, UUID actor) {
    /** Copy identifiers before use. */
    public DecisionCommand {
      retire = List.copyOf(retire);
    }
  }

  /** @param organization organization owning the course
   * @param course owning course
   * @return latest rule-set version, or zero */
  long version(UUID organization, UUID course);

  /** @param transcript source transcript, never directly sent to a model
   * @param scores teacher-confirmed scores
   * @param originalScores scores originally proposed by the evaluator */
  record SourceCase(JsonNode transcript, Map<String, Integer> scores, Map<String, Integer> originalScores) { }

  record Rule(UUID id, UUID attemptId, String criterion, String dimension, String state,
      UUID approvedBy, Long enteredVersion, List<CourseEvaluatorRulesPort.FrozenRule> conflicts) {
    /** Copy conflicts to avoid mutating a stored proposal. */
    public Rule {
      conflicts = List.copyOf(conflicts);
    }
  }

  /** @param rule updated rule
   * @param version current version
   * @param changed whether a new rule set was created */
  record Decision(Rule rule, long version, boolean changed) { }
}
