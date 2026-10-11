package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;

/** Saldo total de los proveedores con uso.
 * @param fundedUsd suma de lo declarado
 * @param consumedUsd suma de lo consumido */
public record FundsBalance(BigDecimal fundedUsd, BigDecimal consumedUsd) {

  /** @return lo declarado menos lo consumido */
  public BigDecimal remainingUsd() {
    return fundedUsd.subtract(consumedUsd);
  }
}
