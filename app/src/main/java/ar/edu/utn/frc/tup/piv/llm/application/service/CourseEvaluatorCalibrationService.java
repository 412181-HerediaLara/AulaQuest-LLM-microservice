package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Une la calibración del curso con el evaluador que eligió (diseño
 * ADR-027 §9.3): la corrida calibra ese modelo y, al activarse, el curso
 * evalúa con él si también aprobó la calibración base (ADR-018, D-4).
 * Sin evaluador propio, se calibra el candidato global, como antes. */
@Service
public class CourseEvaluatorCalibrationService {
  /** Función de las asignaciones por curso, en minúscula como la guarda el puerto. */
  private static final String EVALUATOR = "evaluator";

  /** Asignaciones de modelo por curso. */
  private final CourseModelAssignmentPort assignments;
  /** Modelo con el que corrió cada calibración. */
  private final CalibrationRunDeploymentPort runs;

  /** @param assignmentsParam asignaciones de modelo por curso
   * @param runsParam modelo de cada corrida de calibración */
  public CourseEvaluatorCalibrationService(
      CourseModelAssignmentPort assignmentsParam, CalibrationRunDeploymentPort runsParam) {
    this.assignments = Objects.requireNonNull(assignmentsParam, "assignments es obligatorio");
    this.runs = Objects.requireNonNull(runsParam, "runs es obligatorio");
  }

  /** @param courseId curso
   * @return el evaluador propio del curso (activo o pendiente), si lo hay */
  public Optional<UUID> courseEvaluator(UUID courseId) {
    return assignments.find(courseId, EVALUATOR).map(CourseModelAssignmentPort.Assignment::principal);
  }

  /** Activa el evaluador del curso si la corrida activada lo calibró a él y el
   * modelo ya aprobó la calibración base; si no, sigue pendiente.
   * @param courseId curso
   * @param runId corrida recién activada
   * @return si el evaluador del curso pasó de pendiente a activo */
  public boolean activateCourseEvaluator(UUID courseId, UUID runId) {
    return runs.deployment(courseId, runId)
        .filter(runs::hasPassedBaseCalibration)
        .map(deployment -> assignments.activatePending(courseId, EVALUATOR, deployment))
        .orElse(false);
  }
}
