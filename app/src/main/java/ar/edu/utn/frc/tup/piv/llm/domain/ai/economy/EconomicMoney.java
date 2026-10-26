package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/** Importes financieros exactos; NULL nunca significa costo cero. */
public final class EconomicMoney {
  /** Precisión del costo físico y sus liquidaciones. */
  public static final int SCALE = 8;
  /** Capacidad de NUMERIC(24,8). */
  private static final int INTEGER_DIGITS = 16;

  private EconomicMoney() { }

  /** @param amount importe no negativo
   * @return importe con la precisión del ledger */
  public static BigDecimal nonNegative(BigDecimal amount) {
    Objects.requireNonNull(amount, "amount");
    if (amount.signum() < 0 || amount.scale() > SCALE || amount.precision() - amount.scale() > INTEGER_DIGITS) {
      throw new IllegalArgumentException("Importe financiero inválido");
    }
    return amount.setScale(SCALE, RoundingMode.UNNECESSARY);
  }

  /** @param amount importe financiero
   * @return representación decimal estable, sin conversión a coma flotante */
  public static String format(BigDecimal amount) {
    return Objects.requireNonNull(amount, "amount").setScale(SCALE, RoundingMode.UNNECESSARY).toPlainString();
  }
}
