package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.DimensionMetric;
import java.util.List;
import java.util.UUID;

/** Persistence boundary for auditable subcriterion metrics. */
public interface CalibrationMetricsPort {
  /** @param metric metric to persist */
  void record(CalibrationMetric metric);
  /** @param runId run identifier
   * @return metrics
   */
  List<CalibrationMetric> findByRun(UUID runId);
  /** Errores por dimensión de una corrida con rúbrica global.
   * @param runId run identifier
   * @return un ítem por caso y dimensión; vacío si no los provee
   */
  default List<DimensionMetric> findDimensionsByRun(UUID runId) {
    return List.of();
  }
  /**
   * @param courseId owning course
   * @param runId calibration run
   * @return whether the run belongs to the course
   */
  boolean belongsToCourse(UUID courseId, UUID runId);
}
