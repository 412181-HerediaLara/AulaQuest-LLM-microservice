package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reparte los pesos de las dimensiones excluidas entre las que sí se midieron,
 * de modo que los pesos que quedan suman exactamente 100.
 */
final class WeightRedistribution {

  /** Cien, el total de los pesos. */
  private static final BigDecimal TOTAL = BigDecimal.valueOf(100);

  /** Decimales con que se reparten los pesos. */
  private static final int SCALE = 4;

  private WeightRedistribution() { }

  /**
   * Escala los pesos para que sumen 100; el resto de redondeo va al mayor.
   *
   * @param weights pesos de las dimensiones medidas, en orden
   * @return pesos escalados que suman exactamente 100; vacío si no hay peso
   */
  static Map<String, BigDecimal> rescale(Map<String, BigDecimal> weights) {
    BigDecimal sum = weights.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    Map<String, BigDecimal> scaled = new LinkedHashMap<>();
    if (sum.signum() <= 0) {
      return scaled;
    }
    weights.forEach(
        (key, weight) ->
            scaled.put(key, weight.multiply(TOTAL).divide(sum, SCALE, RoundingMode.HALF_UP)));
    BigDecimal rest = TOTAL.subtract(scaled.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add));
    String largest =
        scaled.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
    scaled.merge(largest, rest, BigDecimal::add);
    return scaled;
  }
}
