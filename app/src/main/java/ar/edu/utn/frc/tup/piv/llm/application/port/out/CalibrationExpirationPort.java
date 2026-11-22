package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Loads and expires calibration runs affected by changed evaluation targets.
 */
public interface CalibrationExpirationPort {
  /** @param familyId rubric family
   * @return active runs of the family */
  List<UUID> byRubricFamily(UUID familyId);

  /** @param familyId golden set family
   * @return active runs of the family */
  List<UUID> byGoldenSetFamily(UUID familyId);

  /** @param courseId course whose calibration is requested
   * @return active runs of the course */
  List<UUID> activeByCourse(UUID courseId);

  /** @param runId run to expire
   * @param reason expiration reason */
  void expire(UUID runId, String reason);

  /** @param runId run to inspect
   * @return stage of the run, or empty */
  Optional<String> stage(UUID runId);

  /** @param runId run to inspect
   * @return active course of the run, or null */
  UUID activeCourse(UUID runId);

  /** @param courseId course that owns the run
   * @param runId run to inspect
   * @return active activation id, or null */
  UUID activeActivation(UUID courseId, UUID runId);

  /** @param runId run to inspect
   * @return whether the run is still a passed (governing) calibration */
  boolean isPassed(UUID runId);

  /**
   * @param runId run to inspect
   * @return course and challenge when the run is a challenge's own
   *   calibration, or empty
   */
  Optional<ChallengeRun> challengeRun(UUID runId);

  /**
   * Frees the active slot a challenge's own calibration holds, so an expired
   * run does not keep it.
   * @param runId challenge run that was expired
   */
  void releaseChallengeSlot(UUID runId);

  /** Challenge that owns a calibration run.
   * @param courseId course of the challenge
   * @param challengeId challenge calibrated by the run */
  record ChallengeRun(UUID courseId, UUID challengeId) { }
}
