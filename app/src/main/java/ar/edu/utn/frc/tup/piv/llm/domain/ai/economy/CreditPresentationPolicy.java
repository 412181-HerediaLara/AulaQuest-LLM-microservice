package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionAmountException;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** CREDITS_V1: representación, nunca autoridad de saldo ni política de admisión. */
public final class CreditPresentationPolicy {
  /** Versión inmutable; no se cambia retroactivamente. */
  public static final String VERSION = "CREDITS_V1";
  /** Unidad visible, distinta de tokens físicos. */
  public static final String UNIT = "CREDITS";
  /** Conversión aprobada, sin margen. */
  public static final BigDecimal FACTOR = new BigDecimal("100000");
  /** Ocho decimales monetarios producen tres decimales de créditos. */
  public static final int EXACT_SCALE = 3;

  private CreditPresentationPolicy() { }

  /** @param usd importe canónico nullable
   * @param rounding regla visual
   * @return proyección sin pérdida de precisión; null sigue desconocido */
  public static Amount convert(BigDecimal usd, RoundingMode rounding) {
    if (usd == null) {
      return null;
    }
    BigDecimal exact = usd.multiply(FACTOR).setScale(EXACT_SCALE, RoundingMode.UNNECESSARY);
    return new Amount(exact.setScale(0, rounding).toPlainString(), exact.toPlainString());
  }

  /** Convierte una escritura entera sin redondear el monto canónico de cuatro decimales. */
  public static String usdForWholeCredits(String credits) {
    if (credits == null || credits.length() > 13 || !credits.matches("[1-9][0-9]*")) {
      throw new InvalidConsumptionAmountException("credits debe ser un entero positivo", null);
    }
    try {
      BigDecimal usd = new BigDecimal(credits)
          .divide(FACTOR, FundsAmount.MAX_DECIMALS, RoundingMode.UNNECESSARY);
      return FundsAmount.parse(usd.toPlainString()).toPlainString();
    } catch (ArithmeticException exception) {
      throw new InvalidConsumptionAmountException(
          "credits debe ser múltiplo de 10 para conservar precisión exacta", exception);
    } catch (InvalidConsumptionAmountException exception) {
      throw new InvalidConsumptionAmountException("credits supera el máximo admitido", exception);
    }
  }

  /** @param usd delta monetario firmado
   * @return dirección independiente del entero redondeado */
  public static String direction(BigDecimal usd) {
    if (usd == null) {
      return "NOT_POSTED";
    }
    return switch (usd.signum()) {
      case -1 -> "DEBIT";
      case 0 -> "NONE";
      default -> "CREDIT";
    };
  }

  /** @param credits entero visual
   * @param exactCredits valor exacto en créditos, no USD */
  public record Amount(String credits, String exactCredits) { }
}
