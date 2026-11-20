package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.CertifiedDeployments;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import java.util.List;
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
  /** Segundo evaluador en {@code course_function_model_config}. */
  private static final String EVALUATOR_B = "evaluator_b";
  /** Árbitro en {@code course_function_model_config}. */
  private static final String ARBITER = "evaluator_arbiter";
  /** Estado de una asignación que rige. */
  private static final String ACTIVE = "ACTIVE";
  /** Estado de una asignación que espera su calibración. */
  private static final String PENDING = "PENDING_CALIBRATION";

  /** Asignaciones de modelo por curso. */
  private final CourseModelAssignmentPort assignments;
  /** Modelo con el que corrió cada calibración. */
  private final CalibrationRunDeploymentPort runs;

  /** Despliegues con que cada corrida certificó al equipo; nulo si no hay. */
  private final CalibratedRubricPort calibrated;

  /** @param assignmentsParam asignaciones de modelo por curso
   * @param runsParam modelo de cada corrida de calibración */
  public CourseEvaluatorCalibrationService(
      CourseModelAssignmentPort assignmentsParam, CalibrationRunDeploymentPort runsParam) {
    this(assignmentsParam, runsParam, null);
  }

  /** @param assignmentsParam asignaciones de modelo por curso
   * @param runsParam modelo de cada corrida de calibración
   * @param calibratedParam despliegues certificados de cada corrida */
  @org.springframework.beans.factory.annotation.Autowired
  public CourseEvaluatorCalibrationService(CourseModelAssignmentPort assignmentsParam,
      CalibrationRunDeploymentPort runsParam, CalibratedRubricPort calibratedParam) {
    this.assignments = Objects.requireNonNull(assignmentsParam, "assignments es obligatorio");
    this.runs = Objects.requireNonNull(runsParam, "runs es obligatorio");
    this.calibrated = calibratedParam;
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

  /** Fija en el curso el equipo que certificó la corrida activada: la
   * asignación de la organización es solo el default de los cursos sin calibrar.
   * No pisa el otro modelo que el docente espera calibrar.
   * @param courseId curso
   * @param runId corrida recién activada
   * @param actorId quién activó la calibración */
  public void pinCertifiedTeam(UUID courseId, UUID runId, UUID actorId) {
    if (calibrated == null || runs.deployment(courseId, runId).isEmpty()) {
      return;
    }
    CertifiedDeployments certified = calibrated.certifiedDeploymentsOf(runId);
    pin(courseId, EVALUATOR, certified.evaluator(), actorId);
    if (certified.teamCertified()) {
      pin(courseId, EVALUATOR_B, certified.evaluatorB(), actorId);
      pin(courseId, ARBITER, certified.arbiter(), actorId);
    }
  }

  private void pin(UUID courseId, String function, UUID deployment, UUID actorId) {
    if (deployment == null) {
      return;
    }
    var current = assignments.find(courseId, function);
    // Una asignación que espera su calibración no se toca, sea del mismo
    // modelo o de otro. Pasarla a activa es de activateCourseEvaluator, que
    // exige la calibración base aprobada; fijarla acá se saltaría esa regla.
    boolean pending = current.filter(found -> PENDING.equals(found.activationState())).isPresent();
    boolean alreadyPinned = current.filter(found -> ACTIVE.equals(found.activationState())
        && deployment.equals(found.principal())).isPresent();
    if (!pending && !alreadyPinned) {
      assignments.replace(courseId, function, new CourseModelAssignmentPort.Assignment(deployment, List.of(), ACTIVE),
          actorId);
    }
  }
}
