package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CourseBudgetEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Decide si la evaluación de un curso puede seguir gastando de su bolsa
 * (US #7901). Lo gastado no se descuenta aparte: es la suma del registro de
 * llamadas, donde cada evaluación ya queda una vez con su curso. Apagado por
 * defecto; con el interruptor apagado, en un curso sin IA o sin total fijado
 * no corta nada. Un fallo al consultar nunca pierde un intento: se evalúa
 * igual y queda un aviso en el log. */
@Component
public class CourseBudgetGate {
  /** Logger de los fallos al consultar la bolsa. */
  private static final Logger LOG = LoggerFactory.getLogger(CourseBudgetGate.class);

  /** Dato de IA del curso, fuente de Courses. */
  private final CourseAiModePort modes;
  /** Total vigente de la bolsa del curso. */
  private final CourseBudgetPort budgets;
  /** Lecturas agregadas del registro de llamadas. */
  private final AiConsumptionQueryPort consumption;
  /** Interruptor de la función evaluador, apagado por defecto. */
  private final boolean enabled;

  /** @param modesParam dato de IA del curso
   * @param budgetsParam bolsa del curso
   * @param consumptionParam consumo acumulado del curso
   * @param enabledParam si el evaluador corta cuando la bolsa se agota */
  public CourseBudgetGate(
      CourseAiModePort modesParam,
      CourseBudgetPort budgetsParam,
      AiConsumptionQueryPort consumptionParam,
      @Value("${llm.consumption.course-budget.enabled:false}") boolean enabledParam) {
    this.modes = modesParam;
    this.budgets = budgetsParam;
    this.consumption = consumptionParam;
    this.enabled = enabledParam;
  }

  /** @return una compuerta apagada: nunca consulta ni corta */
  public static CourseBudgetGate disabled() {
    return new CourseBudgetGate(null, null, null, false);
  }

  /** @param courseCohortId curso/cohorte del intento
   * @return {@code true} si la bolsa del curso ya se gastó y el intento tiene
   *     que esperar; falso con el interruptor apagado, en un curso sin IA, sin
   *     total fijado o si no se pudo consultar */
  public boolean exhausted(UUID courseCohortId) {
    if (!enabled || courseCohortId == null) {
      return false;
    }
    try {
      if (modes.modeOf(courseCohortId) == CourseAiMode.NO_AI) {
        return false;
      }
      Optional<CourseBudgetEntry> total = budgets.latestBudget(courseCohortId);
      return total.isPresent()
          && consumption.consumedInCourse(courseCohortId, true)
                  .compareTo(total.get().totalUsd())
              >= 0;
    } catch (RuntimeException failure) {
      LOG.warn(
          "No se pudo consultar la bolsa del curso {}; se evalúa igual [tipo={}]",
          courseCohortId,
          failure.getClass().getSimpleName());
      return false;
    }
  }
}
