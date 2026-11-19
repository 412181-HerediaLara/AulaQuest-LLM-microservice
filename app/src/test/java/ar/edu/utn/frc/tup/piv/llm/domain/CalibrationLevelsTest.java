package ar.edu.utn.frc.tup.piv.llm.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CalibrationLevelsTest {
  private static final List<Integer> SCALE = List.of(25, 60, 90);
  private static final List<String> KEYS = List.of("AUTONOMY", "CLARITY", "PROGRESSION", "COMPLIANCE", "EFFICIENCY");
  private static final Map<String, List<Integer>> ANCHORS = anchors();
  private static final Map<String, BigDecimal> WEIGHTS = weights();
  private static final CalibrationLevels.Rule RULE = new CalibrationLevels.Rule(new BigDecimal("0.80"), 1, 15);
  private static final Thresholds POINTS = new Thresholds(new BigDecimal("5"), 10, 20);
  private static final Thresholds LEVELS = new Thresholds(new BigDecimal("5"), 10, 20, RULE);

  private static Map<String, List<Integer>> anchors() {
    var all = new LinkedHashMap<String, List<Integer>>();
    KEYS.forEach(key -> all.put(key, SCALE));
    return all;
  }

  private static Map<String, BigDecimal> weights() {
    var all = new LinkedHashMap<String, BigDecimal>();
    int[] values = {30, 25, 20, 15, 10};
    for (int index = 0; index < KEYS.size(); index++) {
      all.put(KEYS.get(index), BigDecimal.valueOf(values[index]));
    }
    return all;
  }

  /** Un caso con la misma nota en cada dimensión salvo las que se pisan. */
  private static Map<String, Integer> scores(int base, Map<String, Integer> overrides) {
    var all = new LinkedHashMap<String, Integer>();
    KEYS.forEach(key -> all.put(key, overrides.getOrDefault(key, base)));
    return all;
  }

  private static CalibrationMetrics.Result judge(
      Map<String, Integer> human, Map<String, Integer> model, Thresholds limits) {
    return CalibrationMetrics.assessDynamic(List.of(human), List.of(model), WEIGHTS, limits, ANCHORS);
  }

  @Test
  void aSingleDimensionReadOneLevelApartFailsPointsButPassesLevels() {
    var human = scores(60, Map.of("EFFICIENCY", 25));
    var model = scores(60, Map.of("EFFICIENCY", 50));

    assertThat(judge(human, model, POINTS).passed()).isFalse();
    var result = judge(human, model, LEVELS);

    assertThat(result.passed()).isTrue();
    assertThat(result.levels().agreement()).isEqualByComparingTo("0.8");
    assertThat(result.levels().maxDistance()).isEqualTo(1);
    assertThat(result.levels().distanceDimension()).isEqualTo("EFFICIENCY");
    assertThat(result.maxIndividualError()).isEqualTo(25);
  }

  @Test
  void aSmallConstantBiasInsideTheSameLevelFailsPointsButPassesLevels() {
    var human = scores(60, Map.of());
    var model = scores(66, Map.of());

    var points = judge(human, model, POINTS);
    var levels = judge(human, model, LEVELS);

    assertThat(points.passed()).isFalse();
    assertThat(points.levels()).isNull();
    assertThat(levels.passed()).isTrue();
    assertThat(levels.levels().agreement()).isEqualByComparingTo("1");
    assertThat(levels.maeFinal()).isEqualByComparingTo("6");
  }

  @Test
  void aModelThatSaysHighWhereTheTeacherSaidLowFailsBothModes() {
    var human = scores(60, Map.of("CLARITY", 25));
    var model = scores(60, Map.of("CLARITY", 90));

    assertThat(judge(human, model, POINTS).passed()).isFalse();
    var result = judge(human, model, LEVELS);

    assertThat(result.passed()).isFalse();
    assertThat(result.levels().maxDistance()).isEqualTo(2);
    assertThat(result.levels().distanceCase()).isEqualTo(1);
    assertThat(result.levels().distanceDimension()).isEqualTo("CLARITY");
  }

  @Test
  void sixtyPercentAgreementFailsBothModes() {
    var human = scores(60, Map.of());
    var model = scores(60, Map.of("AUTONOMY", 90, "EFFICIENCY", 90));

    assertThat(judge(human, model, POINTS).passed()).isFalse();
    var result = judge(human, model, LEVELS);

    assertThat(result.passed()).isFalse();
    assertThat(result.levels().agreement()).isEqualByComparingTo("0.6");
  }

  @Test
  void aFinalScoreFurtherThanTheLimitFailsEvenWithFullAgreement() {
    var result = judge(scores(43, Map.of()), scores(59, Map.of()), LEVELS);

    assertThat(result.levels().agreement()).isEqualByComparingTo("1");
    assertThat(result.maxCaseFinalError()).isEqualByComparingTo("16");
    assertThat(result.passed()).isFalse();
  }

  @Test
  void theWorstFinalCaseIsTheOneWithTheLargestWeightedGap() {
    var close = scores(60, Map.of());
    var far = scores(60, Map.of());
    var farModel = scores(66, Map.of());

    var result = CalibrationMetrics.assessDynamic(
        List.of(close, far), List.of(close, farModel), WEIGHTS, LEVELS, ANCHORS);

    assertThat(result.levels().worstFinalCase()).isEqualTo(2);
  }

  @Test
  void aTieBetweenTwoAnchorsTakesTheLowerLevel() {
    assertThat(CalibrationLevels.levelOf(40, List.of(20, 60))).isZero();
    assertThat(CalibrationLevels.levelOf(41, List.of(20, 60))).isEqualTo(1);
    assertThat(CalibrationLevels.levelOf(0, SCALE)).isZero();
    assertThat(CalibrationLevels.levelOf(100, SCALE)).isEqualTo(2);
  }

  @Test
  void withoutComparableAnchorsTheVerdictFallsBackToPoints() {
    var human = scores(60, Map.of());
    var model = scores(66, Map.of());

    for (Map<String, List<Integer>> none : List.of(Map.<String, List<Integer>>of(), anchorsWithOneLevel())) {
      var result = CalibrationMetrics.assessDynamic(List.of(human), List.of(model), WEIGHTS, LEVELS, none);
      assertThat(result.levels()).isNull();
      assertThat(result.passed()).isFalse();
    }
    assertThat(CalibrationMetrics.assessDynamic(List.of(human), List.of(model), WEIGHTS, LEVELS, null).levels())
        .isNull();
  }

  @Test
  void aDimensionWithoutAnchorsIsLeftOutOfTheLevelAgreement() {
    var partial = new LinkedHashMap<>(ANCHORS);
    partial.remove("EFFICIENCY");
    var human = scores(60, Map.of("EFFICIENCY", 25));
    var model = scores(60, Map.of("EFFICIENCY", 90));

    var result = CalibrationMetrics.assessDynamic(List.of(human), List.of(model), WEIGHTS, LEVELS, partial);

    assertThat(result.levels().agreement()).isEqualByComparingTo("1");
    assertThat(result.passed()).isTrue();
  }

  @Test
  void theFiveFixedDimensionsAreJudgedByLevelToo() {
    Map<Dimension, Integer> weights = new EnumMap<>(Dimension.class);
    int[] values = {30, 25, 20, 15, 10};
    for (Dimension dimension : Dimension.values()) {
      weights.put(dimension, values[dimension.ordinal()]);
    }
    Map<Dimension, Integer> human = new EnumMap<>(Dimension.class);
    Map<Dimension, Integer> model = new EnumMap<>(Dimension.class);
    for (Dimension dimension : Dimension.values()) {
      human.put(dimension, 60);
      model.put(dimension, 66);
    }
    var cases = List.of(new CalibrationMetrics.CaseScores(human, model));

    assertThat(CalibrationMetrics.assess(cases, weights, POINTS, ANCHORS).passed()).isFalse();
    assertThat(CalibrationMetrics.assess(cases, weights, POINTS).levels()).isNull();
    var result = CalibrationMetrics.assess(cases, weights, LEVELS, ANCHORS);
    assertThat(result.passed()).isTrue();
    assertThat(result.levels().agreement()).isEqualByComparingTo("1");
  }

  @Test
  void theRuleRejectsValuesOutOfRange() {
    assertThatThrownBy(() -> new CalibrationLevels.Rule(new BigDecimal("1.1"), 1, 15))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CalibrationLevels.Rule(null, 1, 15)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CalibrationLevels.Rule(BigDecimal.ONE, -1, 15))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CalibrationLevels.Rule(BigDecimal.ONE, 1, -1))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static Map<String, List<Integer>> anchorsWithOneLevel() {
    var single = new LinkedHashMap<String, List<Integer>>();
    KEYS.forEach(key -> single.put(key, List.of(60)));
    return single;
  }

  @Test
  void aDoubtfulCaseCountsInTheTotalButNeverAsAHitNorAsADistance() {
    var human = List.of(scores(60, Map.of()), scores(90, Map.of()));
    var team = List.of(scores(60, Map.of()), scores(25, Map.of()));

    var outcome = CalibrationLevels.measure(human, team, ANCHORS, 1, java.util.Set.of(2));

    // 5 notas acertadas del caso 1 sobre 10: el caso 2 es duda, aunque su nota de A esté lejos.
    assertThat(outcome.agreement()).isEqualByComparingTo("0.5000");
    assertThat(outcome.maxDistance()).isZero();
    assertThat(outcome.doubtfulCases()).isEqualTo(1);
  }

  @Test
  void aRunWhoseCasesAreAllDoubtfulHasNoAgreementAndFailsTheLevelRule() {
    var human = List.of(scores(60, Map.of()));
    var result = CalibrationMetrics.assessDynamic(
        new CalibrationMetrics.DynamicCases(human, human, java.util.Set.of(1)), WEIGHTS, LEVELS, ANCHORS);

    assertThat(result.levels().agreement()).isEqualByComparingTo("0");
    assertThat(result.levels().doubtfulCases()).isEqualTo(1);
    assertThat(result.maeFinal()).isEqualByComparingTo("0");
    assertThat(result.passed()).isFalse();
  }

  @Test
  void aDoubtfulCaseDoesNotEnterTheFinalErrorOfTheOthers() {
    var human = List.of(scores(60, Map.of()), scores(90, Map.of()));
    var team = List.of(scores(60, Map.of()), scores(25, Map.of()));

    var withDoubt = CalibrationMetrics.assessDynamic(
        new CalibrationMetrics.DynamicCases(human, team, java.util.Set.of(2)), WEIGHTS, POINTS, ANCHORS);
    var without = CalibrationMetrics.assessDynamic(human, team, WEIGHTS, POINTS, ANCHORS);

    assertThat(withDoubt.maeFinal()).isEqualByComparingTo("0");
    assertThat(withDoubt.maxCaseFinalError()).isEqualByComparingTo("0");
    assertThat(without.maxCaseFinalError()).isGreaterThan(withDoubt.maxCaseFinalError());
  }
}
