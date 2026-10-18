package ar.edu.utn.frc.tup.piv.llm.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Calcula el desvío máximo por dimensión entre los scores humanos y los del
 * modelo, en valor absoluto y en puntos 0-100. La segunda condición de PAR-14
 * es "ninguna dimensión individual más allá de ±10", así que se toma el peor
 * caso por dimensión entre todos los casos de la corrida. */
public final class CalibrationDeviations {

  private CalibrationDeviations() { }

  /** @param human scores humanos por caso, por clave de dimensión
   * @param model scores del modelo por caso, mismo orden y claves
   * @return desvío máximo absoluto por clave de dimensión */
  public static Map<String, BigDecimal> maxPerDimension(
      List<Map<String, Integer>> human, List<Map<String, Integer>> model) {
    Map<String, BigDecimal> deviations = new LinkedHashMap<>();
    int cases = Math.min(human.size(), model.size());
    for (int index = 0; index < cases; index++) {
      for (Map.Entry<String, Integer> entry : human.get(index).entrySet()) {
        Integer modelScore = model.get(index).get(entry.getKey());
        int difference = Math.abs(entry.getValue() - (modelScore == null ? 0 : modelScore));
        deviations.merge(entry.getKey(), BigDecimal.valueOf(difference), BigDecimal::max);
      }
    }
    return deviations;
  }

  /** Variante para las cinco dimensiones institucionales: la clave viaja en
   * minúscula (autonomy, clarity, progression, compliance, efficiency).
   * @param cases scores humano/modelo por caso con las dimensiones fijas
   * @return desvío máximo absoluto por clave de dimensión */
  public static Map<String, BigDecimal> maxPerDimension(List<CalibrationMetrics.CaseScores> cases) {
    List<Map<String, Integer>> human = new ArrayList<>();
    List<Map<String, Integer>> model = new ArrayList<>();
    for (CalibrationMetrics.CaseScores scores : cases) {
      human.add(lowercase(scores.humanScores()));
      model.add(lowercase(scores.modelScores()));
    }
    return maxPerDimension(human, model);
  }

  private static Map<String, Integer> lowercase(Map<CalibrationMetrics.Dimension, Integer> scores) {
    Map<String, Integer> byName = new LinkedHashMap<>();
    scores.forEach((dimension, score) -> byName.put(dimension.name().toLowerCase(Locale.ROOT), score));
    return byName;
  }
}
