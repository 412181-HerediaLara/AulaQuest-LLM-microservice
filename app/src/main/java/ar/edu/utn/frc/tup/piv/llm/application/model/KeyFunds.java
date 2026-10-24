package ar.edu.utn.frc.tup.piv.llm.application.model;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Saldo cargado de una key: la última corrección más las recargas que
 * siguieron. El consumo se cuenta desde {@code since}.
 * @param fundedUsd saldo cargado desde la última corrección
 * @param since desde cuándo se cuenta el consumo; {@code null} si nunca se cargó
 * @param lastMovement el movimiento más reciente, o {@code null} */
public record KeyFunds(BigDecimal fundedUsd, Instant since, KeyFundsMovement lastMovement) {
  /** Una key a la que nunca se le cargó saldo. */
  public static final KeyFunds NONE = new KeyFunds(BigDecimal.ZERO.setScale(FundsAmount.MAX_DECIMALS), null, null);

  /** @param movements movimientos de una key, del más viejo al más nuevo
   * @return su saldo cargado; {@link #NONE} si no hay ninguno */
  public static KeyFunds of(List<KeyFundsMovement> movements) {
    if (movements == null || movements.isEmpty()) {
      return NONE;
    }
    int start = 0;
    for (int i = movements.size() - 1; i >= 0; i--) {
      if (movements.get(i).movement() == FundsMovement.SET) {
        start = i;
        break;
      }
    }
    BigDecimal funded = BigDecimal.ZERO.setScale(FundsAmount.MAX_DECIMALS);
    for (KeyFundsMovement movement : movements.subList(start, movements.size())) {
      funded = funded.add(movement.entry().amountUsd());
    }
    return new KeyFunds(funded, movements.get(start).entry().createdAt(), movements.get(movements.size() - 1));
  }
}
