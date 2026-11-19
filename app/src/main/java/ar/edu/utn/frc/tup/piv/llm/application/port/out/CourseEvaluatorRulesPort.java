package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Reads the immutable teacher rule snapshot governing an evaluation. */
public interface CourseEvaluatorRulesPort {
  /**
   * @param calibrationRunId calibration that governs the evaluation
   * @param courseId course that owns that calibration
   * @return rules recorded with that run, never the course's current rules
   */
  List<FrozenRule> frozenRulesFor(UUID calibrationRunId, UUID courseId);

  /**
   * @param courseId course whose rules are read
   * @return the rules of the course's latest version, for a rehearsal that is
   *     not a run and so has no frozen snapshot; empty when there are none
   */
  default List<FrozenRule> currentRulesFor(UUID courseId) {
    return List.of();
  }

  /** Records the current version for a run inside the caller's transaction.
   * @param organizationId owning organization
   * @param courseId owning course
   * @param calibrationRunId run starting calibration */
  void snapshotForRun(UUID organizationId, UUID courseId, UUID calibrationRunId);

  /** @param calibrationRunId calibration whose frozen rules are read
   * @param courseId owning course
   * @return ids of the cases of that run that originate a rule entered in
   *     the version the run froze (the cases the new rules were born from) */
  Set<UUID> newRuleOriginCases(UUID calibrationRunId, UUID courseId);

  /** @param calibrationRunId calibration whose frozen rules are read
   * @param courseId owning course
   * @return ids of the rules that entered in the version that run froze */
  Set<UUID> newRuleIds(UUID calibrationRunId, UUID courseId);

  /** @param calibrationRunId calibration to check
   * @param courseId owning course
   * @return true when this governing run has an older rule set */
  boolean isGoverningOutdated(UUID calibrationRunId, UUID courseId);

  /**
   * @param id stable citable rule identifier
   * @param dimension optional rubric dimension
   * @param criterion abstract criterion approved by the teacher
   */
  record FrozenRule(UUID id, String dimension, String criterion) { }
}
