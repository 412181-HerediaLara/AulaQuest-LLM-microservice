package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.MonthSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

/** Resumen del consumo: el mes en curso frente al techo.
 * @param scope periodo, cursos sin IA y rotulo de estimado
 * @param month consumo del mes, techo y proyeccion de cierre */
public record SummaryResponse(
    @JsonUnwrapped ConsumptionScope scope, SummaryMonthResponse month) {

  /** @param filter filtro con el que se consulto
   * @param month resumen del mes
   * @return la respuesta de cable */
  public static SummaryResponse of(ConsumptionFilter filter, MonthSummary month) {
    return new SummaryResponse(
        ConsumptionScope.of(filter), SummaryMonthResponse.from(month));
  }
}
