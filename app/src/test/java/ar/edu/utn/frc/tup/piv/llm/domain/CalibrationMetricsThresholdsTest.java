package ar.edu.utn.frc.tup.piv.llm.domain;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.CaseScores;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CalibrationMetricsThresholdsTest {
  private static final Map<Dimension, Integer> WEIGHTS = Map.of(Dimension.AUTONOMY, 20, Dimension.CLARITY, 20,
      Dimension.PROGRESSION, 20, Dimension.COMPLIANCE, 20, Dimension.EFFICIENCY, 20);
  private static final Thresholds TEST_THRESHOLDS = new Thresholds(new BigDecimal("5"), 10, 10);

  private static Map<Dimension, Integer> all(int value) {
    var scores = new EnumMap<Dimension, Integer>(Dimension.class);
    for (Dimension dimension : Dimension.values()) {
      scores.put(dimension, value);
    }
    return scores;
  }

  private static List<CaseScores> offBy(int points) {
    return List.of(new CaseScores(all(70), all(70 + points)));
  }

  @Test
  void explicitlyConfiguredThresholdsApplyToTheAssessment() {
    assertThat(CalibrationMetrics.assess(offBy(5), WEIGHTS, TEST_THRESHOLDS).passed()).isTrue();
    assertThat(CalibrationMetrics.assess(offBy(6), WEIGHTS, TEST_THRESHOLDS).passed()).isFalse();
  }

  @Test
  void aStricterAverageFailsWhatTheDefaultAccepts() {
    var strict = new Thresholds(new BigDecimal("2"), 10, 10);

    assertThat(CalibrationMetrics.assess(offBy(4), WEIGHTS, strict).passed()).isFalse();
  }

  @Test
  void aLooserAverageAcceptsWhatTheDefaultRejects() {
    var loose = new Thresholds(new BigDecimal("20"), 20, 20);

    assertThat(CalibrationMetrics.assess(offBy(15), WEIGHTS, loose).passed()).isTrue();
  }

  @Test
  void theDimensionThresholdAloneCanFailARunWithAGoodAverage() {
    var human = all(70);
    var model = all(70);
    model.put(Dimension.AUTONOMY, 78);
    var cases = List.of(new CaseScores(human, model));

    assertThat(CalibrationMetrics.assess(cases, WEIGHTS, new Thresholds(new BigDecimal("5"), 10, 7)).passed())
        .isFalse();
    assertThat(CalibrationMetrics.assess(cases, WEIGHTS, new Thresholds(new BigDecimal("5"), 10, 8)).passed())
        .isTrue();
  }

  @Test
  void theDynamicVariantAlsoUsesTheGivenThresholds() {
    var weights = Map.of("A", new BigDecimal("100"));
    var human = List.of(Map.of("A", 70));
    var model = List.of(Map.of("A", 74));

    assertThat(CalibrationMetrics.assessDynamic(human, model, weights, TEST_THRESHOLDS).passed()).isTrue();
    assertThat(CalibrationMetrics.assessDynamic(human, model, weights, new Thresholds(new BigDecimal("3"), 10, 10))
        .passed()).isFalse();
    assertThat(CalibrationMetrics.assessDynamic(human, model, weights, new Thresholds(new BigDecimal("5"), 10, 3))
        .passed()).isFalse();
  }
}
