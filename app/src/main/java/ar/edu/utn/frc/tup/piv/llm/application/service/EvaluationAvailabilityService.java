package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationEngine;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Gates new evaluations; historical completed evaluations are never. */
@Service
public class EvaluationAvailabilityService {
  /** Persistencia del estado de calibración y de la cola de evaluaciones
   * pendientes. */
  private final CalibrationWorkflowService.CalibrationWorkflowStore store;

  /** Cola vieja por desafío ({@code pending_evaluations}), retirada: nada
   * evalúa lo que se encola ahí. La compuerta vigente es {@link CalibrationGate}
   * y no depende de este valor. Apagado por defecto. */
  private final boolean gateEnabled;

  /** Compuerta de la bolsa del curso (US #7901), apagada por defecto. */
  private final CourseBudgetGate budget;

  /** Motor de evaluación según el modo de IA del curso. */
  private final EvaluationEngineSelector engines;

  /** Confirma en el tiempo que un curso estacionado quedó sin IA. */
  private final NoAiConfirmation noAiConfirmation;

  /** @param s persistencia del estado de calibración y de la cola
   * @param gateEnabledParam activa la compuerta; {@code false} por defecto
   * @param budgetParam compuerta de la bolsa del curso
   * @param enginesParam motor de evaluación según el modo del curso
   * @param noAiParam confirmación en el tiempo de un curso sin IA */
  @Autowired
  public EvaluationAvailabilityService(
      CalibrationWorkflowService.CalibrationWorkflowStore s,
      @Value("${llm.evaluations.pending-queue-enabled:false}") boolean gateEnabledParam,
      CourseBudgetGate budgetParam,
      EvaluationEngineSelector enginesParam,
      NoAiConfirmation noAiParam) {
    store = s;
    gateEnabled = gateEnabledParam;
    budget = budgetParam;
    engines = enginesParam;
    noAiConfirmation = noAiParam;
  }

  /** Con el tiempo mínimo por defecto para confirmar un curso sin IA.
   * @param s persistencia del estado de calibración y de la cola
   * @param gateEnabledParam activa la compuerta; {@code false} por defecto
   * @param budgetParam compuerta de la bolsa del curso
   * @param enginesParam motor de evaluación según el modo del curso */
  public EvaluationAvailabilityService(
      CalibrationWorkflowService.CalibrationWorkflowStore s,
      boolean gateEnabledParam,
      CourseBudgetGate budgetParam,
      EvaluationEngineSelector enginesParam) {
    this(s, gateEnabledParam, budgetParam, enginesParam, NoAiConfirmation.defaults());
  }

  /** Sin compuerta de bolsa: solo la de calibración.
   * @param s persistencia del estado de calibración y de la cola
   * @param gateEnabledParam activa la compuerta; {@code false} por defecto */
  public EvaluationAvailabilityService(
      CalibrationWorkflowService.CalibrationWorkflowStore s, boolean gateEnabledParam) {
    this(s, gateEnabledParam, CourseBudgetGate.disabled(), EvaluationEngineSelector.modelOnly());
  }

  /** @param courseCohortId curso/cohorte del intento
   * @return motor con el que se evalúa, según el modo de IA del curso */
  public EvaluationEngine engineFor(UUID courseCohortId) {
    return engines.engineFor(courseCohortId);
  }

  /** @param courseCohortId curso/cohorte con intentos estacionados sin motor
   * @return modo que informa Cursos, sin contarlo en la métrica */
  public CourseAiMode parkedCourseMode(UUID courseCohortId) {
    return engines.courseMode(courseCohortId);
  }

  /** @param courseCohortId curso/cohorte con intentos estacionados sin motor
   * @param mode modo que informó Cursos en esta pasada
   * @return {@code true} si lleva sin IA al menos el tiempo mínimo configurado */
  public boolean confirmedWithoutAi(UUID courseCohortId, CourseAiMode mode) {
    return noAiConfirmation.confirms(courseCohortId, mode);
  }

  /** @param courseCohortId curso/cohorte del intento
   * @return {@code true} si su bolsa se gastó y el intento tiene que esperar */
  public boolean budgetExhausted(UUID courseCohortId) {
    return budget.exhausted(courseCohortId);
  }

  /** Encola si no hay calibración activa. Falso si la compuerta está apagada.
   * Sin calibración asignada lanza {@link CalibrationNotAssignedException}.
   * @param attemptId id del intento a evaluar
   * @param challengeId id del desafío, o null si el evento no lo trae
   * @param idempotencyKey clave de idempotencia del encolado
   * @return true si se encoló; false si ya puede evaluarse */
  public boolean queueWhenUnavailable(UUID attemptId, UUID challengeId, UUID idempotencyKey) {
    if (!gateEnabled || challengeId == null) {
      return false;
    }
    if (store.hasValidCalibration(challengeId)) {
      return false;
    }
    if (!store.enqueue(attemptId, challengeId, idempotencyKey)) {
      throw new CalibrationNotAssignedException(challengeId);
    }
    return true;
  }
}
