package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.HistoricalCalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** Reúne los adaptadores de historial de corridas y estado de curso
 * para la reactivación. */
@Repository
public class HistoricalCalibrationPersistenceAdapter implements HistoricalCalibrationPort {
  /** Adapter reading immutable calibration run history. */
  private final CalibrationRunRepository runs;
  /** Adapter reading the course's current evaluator status. */
  private final CourseEvaluationStatusRepository status;

  /** @param runsParam run history persistence adapter
   * @param statusParam course evaluation status persistence adapter */
  public HistoricalCalibrationPersistenceAdapter(
      CalibrationRunRepository runsParam, CourseEvaluationStatusRepository statusParam) {
    this.runs = runsParam;
    this.status = statusParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<HistoricalRun> findHistoricalRun(UUID courseId, UUID runId) {
    return runs.findHistoricalRun(courseId, runId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<ActiveCalibration> activeCalibration(UUID courseId) {
    return status.activeCalibration(courseId);
  }
}
