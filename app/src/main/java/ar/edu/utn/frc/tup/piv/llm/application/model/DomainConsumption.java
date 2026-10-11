package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Consumo de un dominio de IA en un rango. Sin usuarios ni contenido.
 * @param domain dominio, en snake_case
 * @param totals llamadas, tokens y costo del dominio
 * @param errors llamadas que no terminaron bien
 * @param avgLatencyMs latencia media de las llamadas */
public record DomainConsumption(
    String domain, ConsumptionTotals totals, long errors, double avgLatencyMs) {

  /** Decimales del costo medio, los mismos que guarda el registro. */
  private static final int COST_SCALE = 8;

  /** @return costo medio por llamada, con 8 decimales; cero sin llamadas */
  public BigDecimal avgCostPerCallUsd() {
    if (totals.calls() == 0) {
      return BigDecimal.ZERO;
    }
    return totals
        .costUsd()
        .divide(BigDecimal.valueOf(totals.calls()), COST_SCALE, RoundingMode.HALF_UP);
  }
}
