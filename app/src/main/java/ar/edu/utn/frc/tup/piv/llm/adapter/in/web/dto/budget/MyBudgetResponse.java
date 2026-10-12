package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.ConsumptionFormat;
import ar.edu.utn.frc.tup.piv.llm.application.model.StudentBudgetView;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Lo asignado y consumido por el propio alumno en un curso.
 * @param courseCohortId curso-cohorte
 * @param allocatedUsd total asignado
 * @param consumedUsd costo estimado consumido
 * @param remainingUsd asignado menos consumido
 * @param enforcement siempre {@code INFORMATIVE}: no se corta el uso */
public record MyBudgetResponse(
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("allocated_usd") String allocatedUsd,
    @JsonProperty("consumed_usd") String consumedUsd,
    @JsonProperty("remaining_usd") String remainingUsd,
    String enforcement) {

  /** @param courseCohortId curso-cohorte
   * @param view lo del alumno con importes exactos
   * @return la respuesta de cable */
  public static MyBudgetResponse of(UUID courseCohortId, StudentBudgetView view) {
    return new MyBudgetResponse(
        courseCohortId,
        ConsumptionFormat.usd(view.allocatedUsd()),
        ConsumptionFormat.usd(view.consumedUsd()),
        ConsumptionFormat.usd(view.remainingUsd()),
        CourseBudgetResponse.INFORMATIVE);
  }
}
