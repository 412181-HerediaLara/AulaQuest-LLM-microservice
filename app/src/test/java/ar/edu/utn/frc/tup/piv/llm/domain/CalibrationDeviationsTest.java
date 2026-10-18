package ar.edu.utn.frc.tup.piv.llm.domain;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.CaseScores;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CalibrationDeviationsTest {

  @Test
  void takesTheWorstAbsoluteDeviationPerDimension() {
    var human = List.of(Map.of("clarity", 90, "correctness", 80));
    var model = List.of(Map.of("clarity", 88, "correctness", 70));

    Map<String, BigDecimal> deviations = CalibrationDeviations.maxPerDimension(human, model);

    assertThat(deviations).containsOnlyKeys("clarity", "correctness");
    assertThat(deviations.get("clarity")).isEqualByComparingTo("2");
    assertThat(deviations.get("correctness")).isEqualByComparingTo("10");
  }

  @Test
  void crossCaseMaximumIsAbsoluteNotSigned() {
    var human = List.<Map<String, Integer>>of(Map.of("clarity", 80), Map.of("clarity", 80));
    var model = List.<Map<String, Integer>>of(Map.of("clarity", 92), Map.of("clarity", 70));

    Map<String, BigDecimal> deviations = CalibrationDeviations.maxPerDimension(human, model);

    assertThat(deviations.get("clarity")).isEqualByComparingTo("12");
  }

  @Test
  void missingModelDimensionCountsAsZero() {
    var human = List.<Map<String, Integer>>of(Map.of("clarity", 8));
    var model = List.<Map<String, Integer>>of(Map.of());

    Map<String, BigDecimal> deviations = CalibrationDeviations.maxPerDimension(human, model);

    assertThat(deviations.get("clarity")).isEqualByComparingTo("8");
  }

  @Test
  void fixedDimensionsAreLowercased() {
    var cases = List.of(fixedCase(90, 85));

    Map<String, BigDecimal> deviations = CalibrationDeviations.maxPerDimension(cases);

    assertThat(deviations).containsOnlyKeys(
        "autonomy", "clarity", "progression", "compliance", "efficiency");
    assertThat(deviations.get("autonomy")).isEqualByComparingTo("5");
  }

  private static CaseScores fixedCase(int human, int model) {
    var humanScores = new EnumMap<Dimension, Integer>(Dimension.class);
    var modelScores = new EnumMap<Dimension, Integer>(Dimension.class);
    for (Dimension dimension : Dimension.values()) {
      humanScores.put(dimension, human);
      modelScores.put(dimension, model);
    }
    return new CaseScores(humanScores, modelScores);
  }
}
