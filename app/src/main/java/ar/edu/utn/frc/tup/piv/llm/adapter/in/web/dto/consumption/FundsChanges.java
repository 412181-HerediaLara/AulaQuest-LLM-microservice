package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.FundsChange;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import java.util.UUID;

/** Pedido de cargar saldo a una key, igual para las tres pantallas (admin,
 * curso y "Mis keys"). */
public final class FundsChanges {
  private FundsChanges() { }

  /** @param body monto y motivo
   * @param idempotencyKey header {@code Idempotency-Key}
   * @return el pedido para el servicio
   * @throws InvalidConsumptionParameterException sin cuerpo o sin clave UUID */
  public static FundsChange of(ProviderFundsRequest body, String idempotencyKey) {
    if (body == null) {
      throw new InvalidConsumptionParameterException("amount_usd", "Falta el monto");
    }
    try {
      return new FundsChange(body.amountUsd(), body.reason(),
          UUID.fromString(idempotencyKey == null ? "" : idempotencyKey.trim()));
    } catch (IllegalArgumentException exception) {
      throw new InvalidConsumptionParameterException(
          "Idempotency-Key", "Idempotency-Key es obligatoria y debe ser un UUID", exception);
    }
  }
}
