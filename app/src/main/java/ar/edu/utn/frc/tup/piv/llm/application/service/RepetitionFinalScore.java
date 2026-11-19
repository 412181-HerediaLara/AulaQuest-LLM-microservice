package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.Scoring;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.AttemptScore;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Nota final de una repetición de la calibración, con los pesos de la rúbrica
 * de la corrida: la regla escalonada también exige que las notas finales
 * coincidan ({@code agreementFinal}), igual que cuando se corrige un intento. */
final class RepetitionFinalScore {
  private RepetitionFinalScore() { }

  /** @param scoring pesos de la rúbrica de la corrida
   * @param scores nota de cada dimensión de la repetición
   * @return la nota final ponderada; nulo si los pesos no cubren exactamente
   *     esas dimensiones (la regla entonces compara solo por dimensión) */
  static Integer of(Scoring scoring, Map<String, Integer> scores) {
    Map<String, BigDecimal> weights = lowered(weightsOf(scoring));
    Map<String, Integer> loweredScores = lowered(scores);
    if (weights.isEmpty() || !weights.keySet().equals(loweredScores.keySet())) {
      return null;
    }
    try {
      return AttemptScore.of(loweredScores, weights).overall();
    } catch (IllegalArgumentException invalid) {
      return null;
    }
  }

  private static Map<String, BigDecimal> weightsOf(Scoring scoring) {
    if (scoring == null) {
      return Map.of();
    }
    if (scoring.dynamicWeights() != null && !scoring.dynamicWeights().isEmpty()) {
      return scoring.dynamicWeights();
    }
    Map<String, BigDecimal> byName = new LinkedHashMap<>();
    if (scoring.weights() != null) {
      scoring.weights().forEach((dimension, weight) -> byName.put(dimension.name(), BigDecimal.valueOf(weight)));
    }
    return byName;
  }

  private static <V> Map<String, V> lowered(Map<String, V> values) {
    Map<String, V> lowered = new LinkedHashMap<>();
    values.forEach((key, value) -> lowered.put(key.toLowerCase(Locale.ROOT), value));
    return lowered;
  }
}
