package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Application read boundary for calibration run history. */
public interface CalibrationRunHistoryPort {
  /** @param courseId academic course scope
   * @return safe run summaries ordered newest first */
  List<CalibrationDraftPort.CalibrationRunSummary> findByCourse(UUID courseId);

  /** Reads a bounded history window in the database.
   * @param courseId academic course scope
   * @param limit page size
   * @param offset zero-based offset
   * @return page ordered newest first */
  default List<CalibrationDraftPort.CalibrationRunSummary> findByCourse(UUID courseId, int limit, long offset) {
    return findByCourse(courseId).stream().skip(offset).limit(limit).toList();
  }

  /** Counts history rows for the course.
   * @param courseId academic course scope
   * @return total number of run summaries */
  default long countByCourse(UUID courseId) {
    return findByCourse(courseId).size();
  }

  /** @param courseId academic course scope
   * @param runId run identifier
   * @return summary only when it belongs to the course */
  Optional<CalibrationDraftPort.CalibrationRunSummary> findByCourseAndRun(UUID courseId, UUID runId);

  /** Último resultado terminado de cada modelo que el curso ya calibró.
   * @param courseId academic course scope
   * @return un resultado por modelo, vacío si el curso nunca calibró */
  default List<DeploymentResult> lastResultsByDeployment(UUID courseId) {
    return List.of();
  }

  /** @param deploymentId modelo calibrado
   * @param state estado final de la corrida, p. ej. PASSED o FAILED
   * @param maeFinal error medio final, o {@code null} si no llegó a medirse
   * @param maxIndividualError mayor error individual, o {@code null}
   * @param failureCode causa si falló, o {@code null} */
  record DeploymentResult(
      UUID deploymentId, String state, java.math.BigDecimal maeFinal, Integer maxIndividualError, String failureCode) { }
}
