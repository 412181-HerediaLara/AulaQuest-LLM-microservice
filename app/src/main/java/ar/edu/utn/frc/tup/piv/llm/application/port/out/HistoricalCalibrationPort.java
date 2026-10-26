package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import java.util.Optional;
import java.util.UUID;

/** Minimal persistence operations required to reactivate a historical calibration. */
public interface HistoricalCalibrationPort {
  /** Immutable run facts used to validate historical reactivation.
   * @param id run identifier
   * @param courseId owning course
   * @param state persisted run state
   * @param modelDeploymentId deployment used by the run
   * @param providerFingerprint provider identity captured by the run */
  record HistoricalRun(UUID id, UUID courseId, String state, UUID modelDeploymentId,
      String providerFingerprint) { }

  /** @param courseId course scope
   * @param runId historical run identifier
   * @return the run only if it belongs to the course */
  Optional<HistoricalRun> findHistoricalRun(UUID courseId, UUID runId);

  /** @param courseId course scope
   * @return the current active calibration, if any */
  Optional<ActiveCalibration> activeCalibration(UUID courseId);
}
