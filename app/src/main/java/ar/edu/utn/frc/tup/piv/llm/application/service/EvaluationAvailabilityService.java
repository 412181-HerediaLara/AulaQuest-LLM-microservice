package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationEngine;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Motor de evaluación, bolsa del curso y confirmación de cursos sin IA. */
@Service
public class EvaluationAvailabilityService {
  /** Compuerta de la bolsa del curso (US #7901), apagada por defecto. */
  private final CourseBudgetGate budget;

  /** Motor de evaluación según el modo de IA del curso. */
  private final EvaluationEngineSelector engines;

  /** Confirma en el tiempo que un curso estacionado quedó sin IA. */
  private final NoAiConfirmation noAiConfirmation;

  /** @param budgetParam compuerta de la bolsa del curso
   * @param enginesParam motor de evaluación según el modo del curso
   * @param noAiParam confirmación en el tiempo de un curso sin IA */
  @Autowired
  public EvaluationAvailabilityService(
      CourseBudgetGate budgetParam,
      EvaluationEngineSelector enginesParam,
      NoAiConfirmation noAiParam) {
    budget = budgetParam;
    engines = enginesParam;
    noAiConfirmation = noAiParam;
  }

  /** Con el tiempo mínimo por defecto para confirmar un curso sin IA.
   * @param budgetParam compuerta de la bolsa del curso
   * @param enginesParam motor de evaluación según el modo del curso */
  public EvaluationAvailabilityService(CourseBudgetGate budgetParam, EvaluationEngineSelector enginesParam) {
    this(budgetParam, enginesParam, NoAiConfirmation.defaults());
  }

  /** Sin compuerta de bolsa ni selector propio. */
  public EvaluationAvailabilityService() {
    this(CourseBudgetGate.disabled(), EvaluationEngineSelector.modelOnly());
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
}
