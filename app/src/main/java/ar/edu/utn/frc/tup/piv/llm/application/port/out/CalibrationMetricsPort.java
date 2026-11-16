package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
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
   * El umbral no es un dato persistido: lo agrega el caso de uso con el vigente.
   * @param runId run identifier
   * @return un ítem por caso y dimensión; vacío si no los provee
   */
  default List<DimensionError> findDimensionsByRun(UUID runId) {
    return List.of();
  }
  /**
   * @param courseId owning course
   * @param runId calibration run
   * @return whether the run belongs to the course
   */
  boolean belongsToCourse(UUID courseId, UUID runId);

  /**
   * @param runId calibration run
   * @return whether it is an institutional (platform) run
   */
  boolean isPlatformRun(UUID runId);

  /** @param runId corrida de calibración
   * @param caseId caso del golden set
   * @param dimension clave de la dimensión
   * @param humanScore score docente
   * @param modelScore score del modelo
   * @param absoluteError diferencia absoluta entre ambos
   * @param repetitions notas por dimensión de las repeticiones válidas del caso; nulo si no se guardaron */
  record DimensionError(
      UUID runId,
      UUID caseId,
      String dimension,
      BigDecimal humanScore,
      BigDecimal modelScore,
      BigDecimal absoluteError,
      List<Map<String, Integer>> repetitions) { }
}
