package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.ConsumptionFormat;
import ar.edu.utn.frc.tup.piv.llm.application.model.CoursePool;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Total, asignado y disponible de un curso, como cadenas decimales en USD.
 * @param totalUsd total fijado por el ADMIN
 * @param allocatedUsd suma asignada a los alumnos
 * @param availableUsd lo que todavia se puede asignar */
public record CoursePoolAmounts(
    @JsonProperty("total_usd") String totalUsd,
    @JsonProperty("allocated_usd") String allocatedUsd,
    @JsonProperty("available_usd") String availableUsd) {

  /** @param pool bolsa del curso con importes exactos
   * @return los importes en formato de cable */
  public static CoursePoolAmounts of(CoursePool pool) {
    return new CoursePoolAmounts(
        ConsumptionFormat.usd(pool.totalUsd()),
        ConsumptionFormat.usd(pool.allocatedUsd()),
        ConsumptionFormat.usd(pool.availableUsd()));
  }
}
