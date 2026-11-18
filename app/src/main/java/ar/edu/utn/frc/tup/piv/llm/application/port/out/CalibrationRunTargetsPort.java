package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTargets;
import java.util.Optional;
import java.util.UUID;

/** Reads the immutable resource targets captured by a calibration run. */
public interface CalibrationRunTargetsPort {
  /** @param courseId owning course
   * @param runId calibration run
   * @return selected rubric and Golden Set when the run belongs to the course
   */
  Optional<CalibrationRunTargets> findTargets(UUID courseId, UUID runId);

  /** @param courseId owning course
   * @param runId calibration run
   * @return the delegated user who queued the run, when the run belongs to the
   *     course */
  Optional<UUID> createdBy(UUID courseId, UUID runId);

  /** @param courseId owning course
   * @param runId calibration run
   * @return true if the run calibrates a single challenge (KD1): it never
   *     replaces the course calibration */
  default boolean isChallengeRun(UUID courseId, UUID runId) {
    return false;
  }
}
