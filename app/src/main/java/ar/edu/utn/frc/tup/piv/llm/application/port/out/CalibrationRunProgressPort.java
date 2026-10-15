package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationRun;
import java.util.Optional;
import java.util.UUID;

/** Persistence of run state and progress for the evaluation runner. */
public interface CalibrationRunProgressPort {
  /** @param runId run to load
   * @return run when it exists */
  Optional<CalibrationRun> findById(UUID runId);

  /** @param runId run to update
   * @param progress completion percentage
   * @param maeFinal partial mean absolute error, or null
   * @param maxIndividualError partial maximum individual error, or null */
  void recordProgress(UUID runId, int progress, Double maeFinal, Integer maxIndividualError);
}
