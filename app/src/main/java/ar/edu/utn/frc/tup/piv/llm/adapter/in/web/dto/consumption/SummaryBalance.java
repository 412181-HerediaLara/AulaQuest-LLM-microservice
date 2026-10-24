package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.FundsBalance;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Saldo del resumen: los importes de siempre y cuántos proveedores con uso
 * nunca declararon fondos (0 si todos declararon, aunque fuera 0 USD).
 * @param fundedUsd total aportado vigente
 * @param consumedUsd costo estimado acumulado
 * @param remainingUsd lo declarado menos lo consumido
 * @param undeclaredProviders proveedores con uso sin ninguna declaración de fondos */
public record SummaryBalance(
    @JsonProperty("funded_usd") String fundedUsd,
    @JsonProperty("consumed_usd") String consumedUsd,
    @JsonProperty("remaining_usd") String remainingUsd,
    @JsonProperty("undeclared_providers") int undeclaredProviders) {

  /** @param balance saldo de los proveedores con uso
   * @return el saldo en formato de cable */
  public static SummaryBalance from(FundsBalance balance) {
    var amounts = BalanceAmounts.of(balance.fundedUsd(), balance.consumedUsd());
    return new SummaryBalance(
        amounts.fundedUsd(), amounts.consumedUsd(), amounts.remainingUsd(), balance.undeclaredProviders());
  }
}
