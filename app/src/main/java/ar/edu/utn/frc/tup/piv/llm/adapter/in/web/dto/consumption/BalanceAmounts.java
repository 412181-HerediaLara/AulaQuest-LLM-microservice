package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;

/** Dinero declarado, consumido y restante, como cadenas decimales en USD.
 * @param fundedUsd total aportado vigente
 * @param consumedUsd costo estimado acumulado
 * @param remainingUsd lo declarado menos lo consumido */
public record BalanceAmounts(
    @JsonProperty("funded_usd") String fundedUsd,
    @JsonProperty("consumed_usd") String consumedUsd,
    @JsonProperty("remaining_usd") String remainingUsd) {

  /** @param funded total aportado vigente, exacto
   * @param consumed consumo acumulado, exacto
   * @return los importes en formato de cable */
  public static BalanceAmounts of(BigDecimal funded, BigDecimal consumed) {
    return new BalanceAmounts(
        ConsumptionFormat.usd(funded),
        ConsumptionFormat.usd(consumed),
        ConsumptionFormat.usd(funded.subtract(consumed)));
  }
}
