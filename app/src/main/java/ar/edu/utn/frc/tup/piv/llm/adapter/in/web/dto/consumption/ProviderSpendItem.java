package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.service.AiProviderFundsService.ProviderSpend;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

// Proveedor en "Consumo de IA" con lo que gastaron sus keys en el período
// pedido (2026-10-23); el saldo no depende del período.
/** @param provider saldo del proveedor, al mismo nivel en el JSON
 * @param periodSpentUsd lo que gastaron sus keys en el período
 * @param periodWithoutKeyUsd lo que gastó sin key en el período */
public record ProviderSpendItem(
    @JsonUnwrapped ProviderItemResponse provider,
    @JsonProperty("period_spent_usd") String periodSpentUsd,
    @JsonProperty("period_without_key_usd") String periodWithoutKeyUsd) {

  /** @param spend saldo y gasto del período del proveedor
   * @return el ítem en formato de cable */
  public static ProviderSpendItem from(ProviderSpend spend) {
    return new ProviderSpendItem(ProviderItemResponse.from(spend.balance()),
        ConsumptionFormat.usd(spend.periodSpentUsd()), ConsumptionFormat.usd(spend.periodWithoutKeyUsd()));
  }
}
