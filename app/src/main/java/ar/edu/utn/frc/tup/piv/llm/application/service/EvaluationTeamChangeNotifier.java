package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.AssignmentWarning;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationTeamChangedEvent;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationTeamChangePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationTeamChangePort.Affected;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFamily;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

// Cambiar el segundo evaluador o el árbitro NO suspende la calibración (el
// cambio de identidad del evaluador principal sí): la deja vigente y avisa a los
// docentes de los cursos con calibración vigente, y a los de sus desafíos, que
// el equipo cambió y conviene recalibrar. Es el canal de avisos de calibración:
// un evento en llm.events que consume notificaciones. Al asignar el segundo
// evaluador advierte, sin bloquear, si es de la familia del principal.
/** Aviso de cambio del equipo evaluador y advertencia de familia. */
@Service
public class EvaluationTeamChangeNotifier {
  /** Tipo de evento que se emite cuando cambia el equipo. */
  public static final String CALIBRATION_TEAM_CHANGED = "CALIBRATION_TEAM_CHANGED";

  /** Cursos con calibración vigente. */
  private final EvaluationTeamChangePort affected;
  /** Outbox transaccional de eventos. */
  private final KafkaEventProducer events;
  /** Modelos asignados globalmente, para el evaluador principal que rige. */
  private final FunctionModelAssignmentPort assignments;
  /** Estado vivo de los deployments, para saber su modelo. */
  private final ModelCandidateChainPort chains;

  /** @param affectedParam cursos con calibración vigente
   * @param eventsParam outbox transaccional de eventos
   * @param assignmentsParam asignaciones globales
   * @param chainsParam deployments */
  public EvaluationTeamChangeNotifier(EvaluationTeamChangePort affectedParam, KafkaEventProducer eventsParam,
      FunctionModelAssignmentPort assignmentsParam, ModelCandidateChainPort chainsParam) {
    this.affected = affectedParam;
    this.events = eventsParam;
    this.assignments = assignmentsParam;
    this.chains = chainsParam;
  }

  /** @param function función que se asignó globalmente
   * @param second deployment asignado
   * @return la advertencia si es el segundo evaluador y es de la familia del
   *     evaluador principal global; nulo si no */
  public AssignmentWarning globalWarning(ModelFunction function, UUID second) {
    if (function != ModelFunction.EVALUATOR_B) {
      return null;
    }
    return assignments.findDeploymentId(ModelFunction.EVALUATOR).map(evaluator -> warning(evaluator, second))
        .orElse(null);
  }

  /** @param function función que se asignó en un curso
   * @param evaluator deployment del evaluador principal que rige en el curso
   * @param second deployment asignado
   * @return la advertencia si es el segundo evaluador y es de la misma familia */
  public AssignmentWarning courseWarning(ModelFunction function, UUID evaluator, UUID second) {
    return function == ModelFunction.EVALUATOR_B && evaluator != null ? warning(evaluator, second) : null;
  }

  private AssignmentWarning warning(UUID evaluator, UUID second) {
    var principal = chains.readLive(evaluator);
    var candidate = chains.readLive(second);
    if (principal == null || candidate == null) {
      return null;
    }
    return familyWarning(principal.modelId(), candidate.modelId()).orElse(null);
  }

  /** @param function función
   * @return si es parte del equipo que certifica la calibración (B o árbitro) */
  public static boolean isTeamMember(ModelFunction function) {
    return function == ModelFunction.EVALUATOR_B || function == ModelFunction.EVALUATOR_ARBITER;
  }

  /** Avisa que cambió la función global a los cursos con calibración vigente
   * que la siguen. Va en la transacción del cambio.
   * @param function B o el árbitro
   * @param previous modelo asignado antes, o nulo si no había
   * @param next modelo nuevo
   * @return a cuántos cursos se avisó */
  public int globalChanged(ModelFunction function, UUID previous, UUID next) {
    if (!isTeamMember(function) || next.equals(previous)) {
      return 0;
    }
    List<Affected> courses = affected.followingGlobal(function.name().toLowerCase(Locale.ROOT));
    courses.forEach(course -> emit(function, course));
    return courses.size();
  }

  /** Avisa que cambió la función de un curso, si tiene calibración vigente.
   * @param courseId curso
   * @param function B o el árbitro
   * @param previous modelo que regía antes (el del curso o el global), o nulo
   * @param next modelo que rige ahora, o nulo si no quedó ninguno
   * @return si se avisó */
  public boolean courseChanged(UUID courseId, ModelFunction function, UUID previous, UUID next) {
    if (!isTeamMember(function) || java.util.Objects.equals(previous, next)) {
      return false;
    }
    Optional<Affected> course = affected.forCourse(courseId);
    course.ifPresent(found -> emit(function, found));
    return course.isPresent();
  }

  private void emit(ModelFunction function, Affected course) {
    events.enqueueForCourse(KafkaTopics.LLM_EVENTS, course.courseId().toString(), CALIBRATION_TEAM_CHANGED,
        new CalibrationTeamChangedEvent(course.courseId(), function.name(), course.challengeIds(), course.teacherIds()),
        course.courseId());
  }

  /** @param evaluatorModelId modelo del evaluador principal que rige, o nulo
   * @param secondEvaluatorModelId modelo que se asigna como segundo evaluador
   * @return la advertencia si son de la misma familia; vacío si no */
  public static Optional<AssignmentWarning> familyWarning(String evaluatorModelId, String secondEvaluatorModelId) {
    return ModelFamily.same(evaluatorModelId, secondEvaluatorModelId)
        ? Optional.of(AssignmentWarning.sameFamily()) : Optional.empty();
  }
}
