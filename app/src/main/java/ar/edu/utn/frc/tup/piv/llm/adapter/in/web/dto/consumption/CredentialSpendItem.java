package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.KeySpend;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

// Key en "Consumo de IA" con lo que gastó en el período pedido (2026-10-23);
// el saldo no depende del período.
/** @param key saldo de la key, al mismo nivel en el JSON
 * @param periodSpentUsd lo que gastó la key en el período */
public record CredentialSpendItem(
    @JsonUnwrapped CredentialFundsItem key,
    @JsonProperty("period_spent_usd") String periodSpentUsd) {

  /** @param spend saldo y gasto del período de la key
   * @return el ítem en formato de cable */
  public static CredentialSpendItem from(KeySpend spend) {
    return new CredentialSpendItem(CredentialFundsItem.from(spend.balance()),
        ConsumptionFormat.usd(spend.periodSpentUsd()));
  }
}
