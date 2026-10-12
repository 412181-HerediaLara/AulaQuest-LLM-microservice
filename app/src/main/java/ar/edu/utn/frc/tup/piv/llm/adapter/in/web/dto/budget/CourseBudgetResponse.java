package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.ConsumptionFormat;
import ar.edu.utn.frc.tup.piv.llm.application.model.CourseBudgetView;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.UUID;

// Bolsa de un curso. En la Fase 1 el reparto es solo informativo.
/** @param courseCohortId curso-cohorte
 * @param pool total, asignado y disponible, al nivel del objeto
 * @param consumedUsd costo estimado consumido en el curso
 * @param version version del total; cero si nunca se fijo
 * @param enforcement siempre {@code INFORMATIVE}: no se corta el uso
 * @param update quien fijo el total y cuando, al nivel del objeto */
public record CourseBudgetResponse(
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonUnwrapped CoursePoolAmounts pool,
    @JsonProperty("consumed_usd") String consumedUsd,
    int version,
    String enforcement,
    @JsonUnwrapped BudgetUpdate update) {

  /** Fase 1: se muestra lo que gasta cada alumno, no se corta. */
  public static final String INFORMATIVE = "INFORMATIVE";

  /** @param view bolsa con lo consumido
   * @return la respuesta de cable */
  public static CourseBudgetResponse from(CourseBudgetView view) {
    return new CourseBudgetResponse(
        view.courseCohortId(),
        CoursePoolAmounts.of(view.pool()),
        ConsumptionFormat.usd(view.consumedUsd()),
        view.current() == null ? 0 : view.current().version(),
        INFORMATIVE,
        BudgetUpdate.from(view.current()));
  }
}
