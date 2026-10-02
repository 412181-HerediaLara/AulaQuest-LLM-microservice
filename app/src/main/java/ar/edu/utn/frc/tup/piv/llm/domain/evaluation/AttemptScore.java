package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** El score de un intento: el puntaje por dimensión que dio el evaluador y el
 * agregado 0-100. El agregado lo calcula el código con los pesos fijos de la
 * rúbrica, no el modelo (RF-IA-15).
 * @param overall score agregado 0-100
 * @param dimensions score por dimensión que dio el evaluador */
public record AttemptScore(int overall, Map<String, Integer> dimensions) {
  /** Divisor para convertir el score ponderado acumulado a la escala 0-100. */
  private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
  /** Score/peso máximo válido para una dimensión. */
  private static final int MAX_SCORE = 100;

  /** Copia {@code dimensions} a una estructura inmutable. */
  public AttemptScore {
    dimensions = Map.copyOf(dimensions);
  }

  /** @param scores score por dimensión que dio el evaluador
   * @param weights peso de cada dimensión, deben sumar 100
   * @return el score agregado calculado con los pesos
   * @throws IllegalArgumentException si algún score/peso es inválido */
  public static AttemptScore of(Map<String, Integer> scores, Map<String, Integer> weights) {
    Objects.requireNonNull(scores, "scores no puede ser nulo");
    Objects.requireNonNull(weights, "weights no puede ser nulo");
    if (!scores.keySet().equals(weights.keySet())) {
      throw new IllegalArgumentException(
          "Las dimensiones puntuadas deben coincidir exactamente con las de la rúbrica");
    }
    Map<String, Integer> checked = new LinkedHashMap<>();
    BigDecimal weighted = BigDecimal.ZERO;
    int totalWeight = 0;
    for (String dimension : weights.keySet()) {
      Integer score = scores.get(dimension);
      Integer weight = weights.get(dimension);
      if (score == null || score < 0 || score > MAX_SCORE) {
        throw new IllegalArgumentException("Puntaje inválido para " + dimension);
      }
      if (weight == null || weight < 0 || weight > MAX_SCORE) {
        throw new IllegalArgumentException("Peso inválido para " + dimension);
      }
      checked.put(dimension, score);
      totalWeight += weight;
      weighted = weighted.add(BigDecimal.valueOf(score * weight));
    }
    if (totalWeight != MAX_SCORE) {
      throw new IllegalArgumentException("Los pesos deben sumar 100");
    }
    return new AttemptScore(
        weighted.divide(ONE_HUNDRED, 0, RoundingMode.HALF_UP).intValueExact(), checked);
  }
}
