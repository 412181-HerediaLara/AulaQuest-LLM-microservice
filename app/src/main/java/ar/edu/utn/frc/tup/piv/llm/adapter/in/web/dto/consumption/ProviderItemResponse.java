package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderBalance;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

// Saldo de un proveedor. Sin consulta en vivo, el saldo es el declarado.
/** @param providerKey clave del proveedor
 * @param displayName nombre para mostrar
 * @param amounts declarado, consumido y restante, al nivel del item
 * @param liveStatus LIVE o DECLARED_ONLY
 * @param liveCredit credito en vivo; nulo si no se consulto
 * @param lastFundsUpdate ultima carga; nula si nunca se declaro */
public record ProviderItemResponse(
    @JsonProperty("provider_key") String providerKey,
    @JsonProperty("display_name") String displayName,
    @JsonUnwrapped BalanceAmounts amounts,
    @JsonProperty("live_status") String liveStatus,
    @JsonProperty("live_credit") @JsonInclude(JsonInclude.Include.ALWAYS) LiveCredit liveCredit,
    @JsonProperty("last_funds_update") @JsonInclude(JsonInclude.Include.ALWAYS)
        LastFundsUpdate lastFundsUpdate) {

  /** Estado de un proveedor sin consulta en vivo. */
  public static final String DECLARED_ONLY = "DECLARED_ONLY";

  /** @param balance saldo del proveedor con importes exactos
   * @return el item en formato de cable */
  public static ProviderItemResponse from(ProviderBalance balance) {
    return new ProviderItemResponse(
        balance.providerKey(),
        balance.displayName(),
        BalanceAmounts.of(balance.fundedUsd(), balance.consumedUsd()),
        DECLARED_ONLY,
        null,
        LastFundsUpdate.from(balance.lastUpdate()));
  }
}
