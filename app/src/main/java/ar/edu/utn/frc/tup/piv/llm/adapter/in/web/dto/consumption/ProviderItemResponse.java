package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderBalance;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

// Saldo de un proveedor: la suma de sus keys (2026-10-23). Sin consulta en
// vivo, el saldo es el cargado.
/** @param providerKey clave del proveedor
 * @param displayName nombre para mostrar
 * @param amounts cargado, consumido y restante, al nivel del item
 * @param live LIVE o DECLARED_ONLY y el credito en vivo, al nivel del item
 * @param lastFundsUpdate ultimo movimiento de sus keys; nulo si no hay
 * @param keys cuantas keys suma y lo consumido sin key, al nivel del item */
public record ProviderItemResponse(
    @JsonProperty("provider_key") String providerKey,
    @JsonProperty("display_name") String displayName,
    @JsonUnwrapped BalanceAmounts amounts,
    @JsonUnwrapped Live live,
    @JsonProperty("last_funds_update") @JsonInclude(JsonInclude.Include.ALWAYS)
        LastFundsUpdate lastFundsUpdate,
    @JsonUnwrapped Keys keys) {

  /** Estado de un proveedor sin consulta en vivo. */
  public static final String DECLARED_ONLY = "DECLARED_ONLY";

  /** @param balance saldo del proveedor con importes exactos
   * @return el item en formato de cable */
  public static ProviderItemResponse from(ProviderBalance balance) {
    return new ProviderItemResponse(
        balance.providerKey(),
        balance.displayName(),
        BalanceAmounts.of(balance.fundedUsd(), balance.consumedUsd()),
        new Live(DECLARED_ONLY, null),
        LastFundsUpdate.from(balance.lastUpdate()),
        new Keys(balance.keys().count(), ConsumptionFormat.usd(balance.keys().withoutKeyUsd())));
  }

  /** @param status LIVE o DECLARED_ONLY
   * @param credit credito en vivo; nulo si no se consulto */
  public record Live(
      @JsonProperty("live_status") String status,
      @JsonProperty("live_credit") @JsonInclude(JsonInclude.Include.ALWAYS) LiveCredit credit) { }

  /** @param count cuantas keys suma el proveedor
   * @param withoutKeyUsd consumido sin key, que no descuenta de ningun saldo */
  public record Keys(@JsonProperty("keys") int count, @JsonProperty("without_key_usd") String withoutKeyUsd) { }
}
