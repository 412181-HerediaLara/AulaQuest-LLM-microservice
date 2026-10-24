package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.CredentialBalance;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** Saldo aproximado de una key (2026-10-23), como va en su tarjeta.
 * @param fundedUsd saldo cargado desde la última corrección
 * @param consumedUsd costo de los tokens usados desde entonces
 * @param remainingUsd lo que queda; negativo si se gastó de más
 * @param since desde cuándo se cuenta el consumo; nulo si nunca se cargó
 * @param lastMovement el último movimiento, o nulo */
public record KeyFundsResponse(
    @JsonProperty("funded_usd") String fundedUsd,
    @JsonProperty("consumed_usd") String consumedUsd,
    @JsonProperty("remaining_usd") String remainingUsd,
    @JsonInclude(JsonInclude.Include.ALWAYS) Instant since,
    @JsonProperty("last_movement") @JsonInclude(JsonInclude.Include.ALWAYS) Movement lastMovement) {

  /** @param balance saldo de la key
   * @return el saldo en formato de cable */
  public static KeyFundsResponse from(CredentialBalance balance) {
    var last = balance.funds().lastMovement();
    return new KeyFundsResponse(ConsumptionFormat.usd(balance.fundedUsd()),
        ConsumptionFormat.usd(balance.consumedUsd()), ConsumptionFormat.usd(balance.remainingUsd()),
        balance.funds().since(),
        last == null ? null : new Movement(last.movement().name(), ConsumptionFormat.usd(last.entry().amountUsd()),
            last.entry().createdBy(), last.entry().createdAt()));
  }

  /** @param balances saldo de cada key
   * @return el saldo de cada key en formato de cable, por id */
  public static Map<UUID, KeyFundsResponse> byKey(List<CredentialBalance> balances) {
    return balances.stream().collect(Collectors.toMap(CredentialBalance::credentialId, KeyFundsResponse::from));
  }

  /** @param kind {@code SET} (corrección) o {@code TOP_UP} (recarga)
   * @param amountUsd monto del movimiento
   * @param by quien lo cargó
   * @param at cuándo */
  public record Movement(String kind, @JsonProperty("amount_usd") String amountUsd, UUID by, Instant at) { }
}
