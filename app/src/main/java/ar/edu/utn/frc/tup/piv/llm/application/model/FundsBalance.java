package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;

/** Saldo total de los proveedores con uso.
 * @param fundedUsd suma de lo declarado
 * @param consumedUsd suma de lo consumido
 * @param undeclaredProviders proveedores con uso que nunca declararon fondos */
public record FundsBalance(BigDecimal fundedUsd, BigDecimal consumedUsd, int undeclaredProviders) {

  /** @return lo declarado menos lo consumido */
  public BigDecimal remainingUsd() {
    return fundedUsd.subtract(consumedUsd);
  }
}
