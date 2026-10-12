package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.math.BigDecimal;

/** Monto menor al minimo permitido, por ejemplo a lo ya consumido (422). */
public class AmountBelowMinimumException extends InvalidConsumptionAmountException {
  private static final long serialVersionUID = 1L;

  /** Menor monto que se habria aceptado. */
  private final BigDecimal minimum;

  /** @param message por que el monto es insuficiente
   * @param minimumUsdParam menor monto que se habria aceptado */
  public AmountBelowMinimumException(String message, BigDecimal minimumUsdParam) {
    super(message, null);
    this.minimum = minimumUsdParam;
  }

  /** @return menor monto que se habria aceptado */
  public BigDecimal minimumUsd() {
    return minimum;
  }
}
