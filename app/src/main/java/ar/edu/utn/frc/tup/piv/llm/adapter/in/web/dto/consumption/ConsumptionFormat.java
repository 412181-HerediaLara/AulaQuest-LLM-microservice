package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Formato de cable de las cifras de consumo.
 * El dinero viaja como cadena decimal exacta, nunca como numero JSON. */
public final class ConsumptionFormat {
  /** Decimales del dinero en el cable. */
  private static final int MONEY_SCALE = 4;
  /** Decimales de los porcentajes en el cable. */
  private static final int PERCENT_SCALE = 2;
  /** Cien, para pasar una proporcion a porcentaje. */
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

  private ConsumptionFormat() {
    // Clase utilitaria.
  }

  /** @param exact monto exacto, con los decimales que guarda el registro
   * @return el monto en USD con 4 decimales, redondeado una sola vez */
  public static String usd(BigDecimal exact) {
    return exact.setScale(MONEY_SCALE, RoundingMode.HALF_UP).toPlainString();
  }

  /** @param cost costo exacto total
   * @param calls cantidad de llamadas
   * @return costo medio por llamada con 4 decimales; cero sin llamadas */
  public static String averageUsd(BigDecimal cost, long calls) {
    if (calls == 0) {
      return usd(BigDecimal.ZERO);
    }
    return cost.divide(BigDecimal.valueOf(calls), MONEY_SCALE, RoundingMode.HALF_UP)
        .toPlainString();
  }

  /** @param part monto parcial, por ejemplo el costo del mes
   * @param whole monto total, por ejemplo el techo mensual
   * @return el porcentaje con 2 decimales; cero si el total es cero */
  public static String percent(BigDecimal part, BigDecimal whole) {
    if (whole.signum() == 0) {
      return BigDecimal.ZERO.setScale(PERCENT_SCALE).toPlainString();
    }
    return part.multiply(HUNDRED)
        .divide(whole, PERCENT_SCALE, RoundingMode.HALF_UP)
        .toPlainString();
  }

  /** @param part cantidad parcial, por ejemplo los errores
   * @param whole cantidad total, por ejemplo las llamadas
   * @return el porcentaje con 2 decimales; cero si el total es cero */
  public static String percent(long part, long whole) {
    if (whole == 0) {
      return BigDecimal.ZERO.setScale(PERCENT_SCALE).toPlainString();
    }
    return BigDecimal.valueOf(part)
        .multiply(HUNDRED)
        .divide(BigDecimal.valueOf(whole), PERCENT_SCALE, RoundingMode.HALF_UP)
        .toPlainString();
  }
}
