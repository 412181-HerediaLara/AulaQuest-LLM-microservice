package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Con que se consulto: periodo, cursos sin IA y rotulo de estimado.
 * @param period periodo consultado
 * @param includeNonAi si se incluyeron los cursos sin IA
 * @param estimated siempre verdadero: el costo es una estimacion */
public record ConsumptionScope(
    ConsumptionPeriodResponse period,
    @JsonProperty("include_non_ai") boolean includeNonAi,
    boolean estimated) {

  /** @param filter filtro con el que se consulto
   * @return el alcance de esa consulta */
  public static ConsumptionScope of(ConsumptionFilter filter) {
    return new ConsumptionScope(
        ConsumptionPeriodResponse.of(filter), filter.includeNonAi(), true);
  }
}
