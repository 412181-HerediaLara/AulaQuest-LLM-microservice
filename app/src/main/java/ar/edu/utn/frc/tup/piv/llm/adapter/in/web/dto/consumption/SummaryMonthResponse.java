package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.MonthSummary;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

/** El mes en curso: consumo, techo y proyeccion de cierre.
 * @param month mes calendario, con formato aaaa-mm
 * @param volume llamadas y tokens, al nivel del mes
 * @param cost costo, techo, porcentaje del techo y proyeccion
 * @param partial si el mes todavia no termino */
public record SummaryMonthResponse(
    String month,
    @JsonUnwrapped ConsumptionVolume volume,
    @JsonUnwrapped MonthCost cost,
    @JsonProperty("is_partial") boolean partial) {

  /** @param summary resumen del mes con importes exactos
   * @return el mes en formato de cable */
  public static SummaryMonthResponse from(MonthSummary summary) {
    var totals = summary.totals();
    return new SummaryMonthResponse(
        summary.month().toString(),
        new ConsumptionVolume(totals.calls(), totals.tokensIn(), totals.tokensOut()),
        new MonthCost(
            ConsumptionFormat.usd(totals.costUsd()),
            ConsumptionFormat.usd(summary.ceilingUsd()),
            ConsumptionFormat.percent(totals.costUsd(), summary.ceilingUsd()),
            ConsumptionFormat.usd(summary.projectedCloseUsd())),
        summary.partial());
  }
}
