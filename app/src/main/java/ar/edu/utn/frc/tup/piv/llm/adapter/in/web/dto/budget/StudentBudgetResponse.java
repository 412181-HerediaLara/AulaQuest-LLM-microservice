package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.ConsumptionFormat;
import ar.edu.utn.frc.tup.piv.llm.application.model.StudentBudgetView;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Lo asignado y consumido por un alumno, como cadenas decimales en USD.
 * @param studentId alumno, solo su identificador
 * @param allocatedUsd total asignado
 * @param consumedUsd costo estimado consumido
 * @param remainingUsd asignado menos consumido
 * @param minimumUsd menor monto que se le puede asignar: lo ya consumido */
public record StudentBudgetResponse(
    @JsonProperty("student_id") UUID studentId,
    @JsonProperty("allocated_usd") String allocatedUsd,
    @JsonProperty("consumed_usd") String consumedUsd,
    @JsonProperty("remaining_usd") String remainingUsd,
    @JsonProperty("minimum_usd") String minimumUsd) {

  /** @param view alumno con importes exactos
   * @return la respuesta de cable */
  public static StudentBudgetResponse from(StudentBudgetView view) {
    return new StudentBudgetResponse(
        view.studentId(),
        ConsumptionFormat.usd(view.allocatedUsd()),
        ConsumptionFormat.usd(view.consumedUsd()),
        ConsumptionFormat.usd(view.remainingUsd()),
        ConsumptionFormat.usd(view.consumedUsd()));
  }
}
