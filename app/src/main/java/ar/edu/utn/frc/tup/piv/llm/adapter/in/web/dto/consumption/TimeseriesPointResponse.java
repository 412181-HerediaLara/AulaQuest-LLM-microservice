package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionPoint;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.LocalDate;

/** Un periodo de la evolucion, con o sin consumo.
 * @param periodStart primer dia del periodo, en UTC
 * @param periodEnd ultimo dia del periodo, incluido
 * @param volume llamadas y tokens, al nivel del punto
 * @param costUsd costo estimado, cadena decimal
 * @param partial si el periodo todavia no termino */
public record TimeseriesPointResponse(
    @JsonProperty("period_start") LocalDate periodStart,
    @JsonProperty("period_end") LocalDate periodEnd,
    @JsonUnwrapped ConsumptionVolume volume,
    @JsonProperty("cost_usd") String costUsd,
    @JsonProperty("is_partial") boolean partial) {

  /** @param point periodo con sus totales exactos
   * @return el punto en formato de cable */
  public static TimeseriesPointResponse from(ConsumptionPoint point) {
    var totals = point.totals();
    return new TimeseriesPointResponse(
        point.periodStart(),
        point.periodEnd(),
        new ConsumptionVolume(totals.calls(), totals.tokensIn(), totals.tokensOut()),
        ConsumptionFormat.usd(totals.costUsd()),
        point.partial());
  }
}
