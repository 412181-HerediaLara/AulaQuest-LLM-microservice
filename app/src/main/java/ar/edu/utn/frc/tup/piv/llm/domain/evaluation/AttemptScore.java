package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Score de intento: puntajes parciales (modelo) y agregado (código).
 * @param overall score agregado 0-100
 * @param dimensions score por dimensión
 */
public record AttemptScore(int overall, Map<String, Integer> dimensions) {

  /** Constante cien. */
  private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

  /** Valida. */
  public AttemptScore {
    dimensions = Map.copyOf(dimensions);
  }

  /**
   * @param scores scores del evaluador
   * @param weights pesos de dimensión
   * @return score agregado
   */
  public static AttemptScore of(Map<String, Integer> scores, Map<String, BigDecimal> weights) {
    Objects.requireNonNull(scores, "scores no puede ser nulo");
    Objects.requireNonNull(weights, "weights no puede ser nulo");
    if (!scores.keySet().equals(weights.keySet())) {
      throw new IllegalArgumentException("Dimensiones puntuadas deben coincidir con la rúbrica");
    }
    Map<String, Integer> checked = new LinkedHashMap<>();
    BigDecimal weighted = BigDecimal.ZERO;
    BigDecimal totalWeight = BigDecimal.ZERO;
    for (String dimension : weights.keySet()) {
      Integer score = scores.get(dimension);
      BigDecimal weight = weights.get(dimension);
      if (score == null || score < 0 || score > ONE_HUNDRED.intValue()) {
        throw new IllegalArgumentException("Puntaje inválido para " + dimension);
      }
      if (weight == null || weight.compareTo(BigDecimal.ZERO) < 0 || weight.compareTo(ONE_HUNDRED) > 0) {
        throw new IllegalArgumentException("Peso inválido para " + dimension);
      }
      checked.put(dimension, score);
      totalWeight = totalWeight.add(weight);
      weighted = weighted.add(BigDecimal.valueOf(score).multiply(weight));
    }
    if (totalWeight.compareTo(ONE_HUNDRED) != 0) {
      throw new IllegalArgumentException("Los pesos deben sumar 100");
    }
    return new AttemptScore(
        weighted.divide(ONE_HUNDRED, 0, RoundingMode.HALF_UP).intValueExact(), checked);
  }
}
