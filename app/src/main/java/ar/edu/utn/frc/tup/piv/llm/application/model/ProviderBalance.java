package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;

/** Saldo de un proveedor: lo declarado menos lo consumido.
 * @param providerKey proveedor, en minusculas
 * @param displayName nombre para mostrar
 * @param fundedUsd total aportado vigente; cero si nunca se declaro
 * @param consumedUsd costo estimado acumulado
 * @param lastUpdate ultima carga de fondos, o {@code null} si no hay */
public record ProviderBalance(
    String providerKey,
    String displayName,
    BigDecimal fundedUsd,
    BigDecimal consumedUsd,
    ProviderFundsEntry lastUpdate) {

  /** @return lo declarado menos lo consumido; negativo si se gasto de mas */
  public BigDecimal remainingUsd() {
    return fundedUsd.subtract(consumedUsd);
  }
}
