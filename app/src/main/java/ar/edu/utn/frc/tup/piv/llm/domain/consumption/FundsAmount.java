package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.math.BigDecimal;

/** Monto de fondos en USD: cadena decimal exacta, no negativa, con a lo
 * sumo 4 decimales y 8 digitos enteros (la columna NUMERIC(12,4)). */
public final class FundsAmount {
  /** Decimales maximos del dinero en el cable. */
  public static final int MAX_DECIMALS = 4;
  /** Digitos enteros maximos de NUMERIC(12,4). */
  private static final int MAX_INTEGER_DIGITS = 8;

  private FundsAmount() {
    // Clase utilitaria.
  }

  /** @param text monto recibido, por ejemplo {@code "20.0000"}
   * @return el monto exacto, con 4 decimales
   * @throws InvalidConsumptionAmountException si no cumple las reglas */
  public static BigDecimal parse(String text) {
    if (text == null || text.isBlank()) {
      throw new InvalidConsumptionAmountException("amount_usd es obligatorio", null);
    }
    BigDecimal amount;
    try {
      amount = new BigDecimal(text.trim());
    } catch (NumberFormatException exception) {
      throw new InvalidConsumptionAmountException(
          "amount_usd debe ser una cadena decimal, por ejemplo 20.0000", exception);
    }
    if (amount.signum() < 0) {
      throw new InvalidConsumptionAmountException("amount_usd no puede ser negativo", null);
    }
    BigDecimal normalized = amount.stripTrailingZeros();
    if (normalized.scale() > MAX_DECIMALS) {
      throw new InvalidConsumptionAmountException(
          "amount_usd admite como maximo " + MAX_DECIMALS + " decimales", null);
    }
    if (normalized.precision() - normalized.scale() > MAX_INTEGER_DIGITS) {
      throw new InvalidConsumptionAmountException("amount_usd es demasiado grande", null);
    }
    return amount.setScale(MAX_DECIMALS);
  }
}
