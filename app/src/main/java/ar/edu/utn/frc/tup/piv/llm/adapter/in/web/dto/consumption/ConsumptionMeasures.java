package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

/** Cifras de un dominio, que viajan al nivel de su item.
 * @param volume llamadas y tokens
 * @param cost costo total y medio
 * @param errors errores y su tasa */
public record ConsumptionMeasures(
    @JsonUnwrapped ConsumptionVolume volume,
    @JsonUnwrapped ConsumptionCost cost,
    @JsonUnwrapped ConsumptionErrors errors) {

  /** @param totals llamadas, tokens y costo exactos
   * @param errors llamadas que no terminaron bien
   * @return las cifras en formato de cable */
  public static ConsumptionMeasures of(ConsumptionTotals totals, long errors) {
    return new ConsumptionMeasures(
        new ConsumptionVolume(totals.calls(), totals.tokensIn(), totals.tokensOut()),
        new ConsumptionCost(
            ConsumptionFormat.usd(totals.costUsd()),
            ConsumptionFormat.averageUsd(totals.costUsd(), totals.calls())),
        new ConsumptionErrors(errors, ConsumptionFormat.percent(errors, totals.calls())));
  }
}
