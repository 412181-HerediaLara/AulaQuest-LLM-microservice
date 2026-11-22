package ar.edu.utn.frc.tup.piv.llm.domain;

import static ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension.AUTONOMY;
import static ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension.CLARITY;
import static ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension.COMPLIANCE;
import static ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension.EFFICIENCY;
import static ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension.PROGRESSION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;

class CalibrationMetricsTest {
  private static final Map<CalibrationMetrics.Dimension, Integer> WEIGHTS =
      Map.of(AUTONOMY, 30, CLARITY, 25, PROGRESSION, 20, COMPLIANCE, 15, EFFICIENCY, 10);
  private static final Thresholds TEST_THRESHOLDS = new Thresholds(new BigDecimal("5"), 10, 10);

  @Test
  void assess_shouldPass_whenMaeAndEveryIndividualErrorMeetTheThresholds() {
    var result = CalibrationMetrics.assess(List.of(caseScores(80, 76)), WEIGHTS, TEST_THRESHOLDS);
    assertThat(result.maeFinal()).isEqualByComparingTo(new BigDecimal("4.0000"));
    assertThat(result.maxIndividualError()).isEqualTo(4);
    assertThat(result.passed()).isTrue();
  }

  @Test
  void assess_shouldFail_whenMaeExceedsFiveEvenWithoutIndividualOutlier() {
    var result = CalibrationMetrics.assess(List.of(caseScores(80, 74)), WEIGHTS, TEST_THRESHOLDS);
    assertThat(result.maeFinal()).isEqualByComparingTo(new BigDecimal("6.0000"));
    assertThat(result.maxIndividualError()).isEqualTo(6);
    assertThat(result.passed()).isFalse();
  }

  @Test
  void assess_shouldFail_whenOneDimensionExceedsTenEvenWithAcceptableMae() {
    var result =
        CalibrationMetrics.assess(
            List.of(
                new CalibrationMetrics.CaseScores(
                    Map.of(
                        AUTONOMY, 80, CLARITY, 80, PROGRESSION, 80, COMPLIANCE, 80, EFFICIENCY, 80),
                    Map.of(
                        AUTONOMY,
                        91,
                        CLARITY,
                        80,
                        PROGRESSION,
                        80,
                        COMPLIANCE,
                        80,
                        EFFICIENCY,
                        80))),
            WEIGHTS,
            TEST_THRESHOLDS);
    assertThat(result.maeFinal()).isEqualByComparingTo(new BigDecimal("3.3000"));
    assertThat(result.maxIndividualError()).isEqualTo(11);
    assertThat(result.passed()).isFalse();
  }

  @Test
  void assess_shouldRejectWeightsThatDoNotTotalOneHundred() {
    assertThatThrownBy(
            () ->
                CalibrationMetrics.assess(
                    List.of(caseScores(80, 80)),
                    Map.of(
                        AUTONOMY,
                        20,
                        CLARITY,
                        20,
                        PROGRESSION,
                        20,
                        COMPLIANCE,
                        20,
                        EFFICIENCY,
                        10),
                    TEST_THRESHOLDS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Weights must total 100");
  }

  @Test
  void assess_shouldRejectNullOrEmptyCases() {
    assertThatThrownBy(() -> CalibrationMetrics.assess(null, WEIGHTS, TEST_THRESHOLDS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("A calibration needs at least one case");
    assertThatThrownBy(() -> CalibrationMetrics.assess(List.of(), WEIGHTS, TEST_THRESHOLDS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("A calibration needs at least one case");
  }

  @Test
  void assessDynamic_evaluatesCustomDimensionsCorrectly() {
    var human = List.of(Map.of("code_quality", 80, "test_runner", 90));
    var model = List.of(Map.of("code_quality", 75, "test_runner", 85));
    var weights = Map.of("code_quality", new BigDecimal("60"), "test_runner", new BigDecimal("40"));

    var result = CalibrationMetrics.assessDynamic(human, model, weights, TEST_THRESHOLDS);
    // humanFinal = 80*0.6 + 90*0.4 = 48 + 36 = 84
    // modelFinal = 75*0.6 + 85*0.4 = 45 + 34 = 79
    // error = |84 - 79| = 5.0000, maxIndividualError = 5
    assertThat(result.maeFinal()).isEqualByComparingTo(new BigDecimal("5.0000"));
    assertThat(result.maxIndividualError()).isEqualTo(5);
    assertThat(result.passed()).isTrue();
  }

  @Test
  void assessDynamic_supportsFractionalDimensionWeights() {
    var human = List.of(Map.of("code_quality", 80, "test_runner", 90));
    var model = List.of(Map.of("code_quality", 75, "test_runner", 85));
    var weights = Map.of(
        "code_quality", new BigDecimal("60.5"), "test_runner", new BigDecimal("39.5"));

    var result = CalibrationMetrics.assessDynamic(human, model, weights, TEST_THRESHOLDS);

    assertThat(result.maeFinal()).isEqualByComparingTo(new BigDecimal("5.0000"));
    assertThat(result.maxIndividualError()).isEqualTo(5);
  }

  @Test
  void assess_shouldRejectNullOrIncompleteWeights() {
    assertThatThrownBy(() -> CalibrationMetrics.assess(
        List.of(caseScores(80, 80)), null, TEST_THRESHOLDS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Weights must define the five dimensions");
    assertThatThrownBy(
            () ->
                CalibrationMetrics.assess(
                    List.of(caseScores(80, 80)), Map.of(AUTONOMY, 40, CLARITY, 40),
                    TEST_THRESHOLDS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Weights must define the five dimensions");
  }

  @Test
  void assess_shouldRejectInvalidWeightsPerDimension() {
    var negative =
        Map.of(AUTONOMY, -1, CLARITY, 25, PROGRESSION, 20, COMPLIANCE, 15, EFFICIENCY, 10);
    assertThatThrownBy(() -> CalibrationMetrics.assess(
        List.of(caseScores(80, 80)), negative, TEST_THRESHOLDS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Invalid weight for AUTONOMY");
    var over = Map.of(AUTONOMY, 30, CLARITY, 25, PROGRESSION, 20, COMPLIANCE, 150, EFFICIENCY, 10);
    assertThatThrownBy(() -> CalibrationMetrics.assess(
        List.of(caseScores(80, 80)), over, TEST_THRESHOLDS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Invalid weight for COMPLIANCE");
    Map<CalibrationMetrics.Dimension, Integer> missing = new HashMap<>(WEIGHTS);
    missing.put(EFFICIENCY, null);
    assertThatThrownBy(() -> CalibrationMetrics.assess(
        List.of(caseScores(80, 80)), missing, TEST_THRESHOLDS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Invalid weight for EFFICIENCY");
  }

  @Test
  void caseScores_shouldRejectNullOrIncompleteHumanScores() {
    assertThatThrownBy(() -> new CalibrationMetrics.CaseScores(null, validModel()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("human scores must define the five dimensions");
    assertThatThrownBy(() -> new CalibrationMetrics.CaseScores(Map.of(AUTONOMY, 80), validModel()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("human scores must define the five dimensions");
  }

  @Test
  void caseScores_shouldRejectInvalidHumanScores() {
    Map<CalibrationMetrics.Dimension, Integer> over = new HashMap<>(validHuman());
    over.put(EFFICIENCY, 101);
    assertThatThrownBy(() -> new CalibrationMetrics.CaseScores(over, validModel()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Invalid human score for EFFICIENCY");
    Map<CalibrationMetrics.Dimension, Integer> missing = new HashMap<>(validHuman());
    missing.put(COMPLIANCE, null);
    assertThatThrownBy(() -> new CalibrationMetrics.CaseScores(missing, validModel()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Invalid human score for COMPLIANCE");
  }

  @Test
  void caseScores_shouldRejectInvalidModelScores() {
    assertThatThrownBy(() -> new CalibrationMetrics.CaseScores(validHuman(), null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("model scores must define the five dimensions");
    assertThatThrownBy(() -> new CalibrationMetrics.CaseScores(validHuman(), Map.of(AUTONOMY, 80)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("model scores must define the five dimensions");
    Map<CalibrationMetrics.Dimension, Integer> negative = new HashMap<>(validModel());
    negative.put(AUTONOMY, -5);
    assertThatThrownBy(() -> new CalibrationMetrics.CaseScores(validHuman(), negative))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Invalid model score for AUTONOMY");
  }

  private CalibrationMetrics.CaseScores caseScores(int human, int model) {
    return new CalibrationMetrics.CaseScores(validHuman(human), validModel(model));
  }

  private static Map<CalibrationMetrics.Dimension, Integer> validHuman() {
    return validHuman(80);
  }

  private static Map<CalibrationMetrics.Dimension, Integer> validModel() {
    return validModel(80);
  }

  private static Map<CalibrationMetrics.Dimension, Integer> validHuman(int value) {
    return Map.of(
        AUTONOMY, value, CLARITY, value, PROGRESSION, value, COMPLIANCE, value, EFFICIENCY, value);
  }

  private static Map<CalibrationMetrics.Dimension, Integer> validModel(int value) {
    return Map.of(
        AUTONOMY, value, CLARITY, value, PROGRESSION, value, COMPLIANCE, value, EFFICIENCY, value);
  }

  /** Veredicto D: umbrales 5 (MAE), 10 (nota final por caso) y 20 (dimensión). */
  private static final Thresholds VERDICT = new Thresholds(new BigDecimal("5"), 10, 20);
  /** Cinco dimensiones de 20 puntos cada una, como en el veredicto D de referencia. */
  private static final Map<CalibrationMetrics.Dimension, Integer> EQUAL_WEIGHTS =
      Map.of(AUTONOMY, 20, CLARITY, 20, PROGRESSION, 20, COMPLIANCE, 20, EFFICIENCY, 20);
  private static final List<String> KEYS = List.of("A", "B", "C", "D", "E");
  private static final Map<String, BigDecimal> DYNAMIC_WEIGHTS = Map.of(
      "A", BigDecimal.valueOf(20), "B", BigDecimal.valueOf(20), "C", BigDecimal.valueOf(20),
      "D", BigDecimal.valueOf(20), "E", BigDecimal.valueOf(20));

  /** Caso con el docente en 50 en todas las dimensiones y el modelo corrido por dimensión. */
  private static CalibrationMetrics.CaseScores shifted(int... deltas) {
    var model = new EnumMap<CalibrationMetrics.Dimension, Integer>(CalibrationMetrics.Dimension.class);
    var dimensions = CalibrationMetrics.Dimension.values();
    for (int i = 0; i < dimensions.length; i++) {
      model.put(dimensions[i], 50 + deltas[i]);
    }
    return new CalibrationMetrics.CaseScores(validHuman(50), model);
  }

  private static CalibrationMetrics.CaseScores uniform(int delta) {
    return shifted(delta, delta, delta, delta, delta);
  }

  private static Map<String, Integer> dynamicHuman() {
    return dynamicModel(0, 0, 0, 0, 0);
  }

  private static Map<String, Integer> dynamicModel(int... deltas) {
    var scores = new java.util.LinkedHashMap<String, Integer>();
    for (int i = 0; i < KEYS.size(); i++) {
      scores.put(KEYS.get(i), 50 + deltas[i]);
    }
    return scores;
  }

  @Test
  void verdictD_approvesNoiseOfTwoPointsPerDimension() {
    var result = CalibrationMetrics.assess(
        List.of(shifted(2, -2, 2, -2, 2), shifted(-2, 2, -2, 2, -2), shifted(1, 1, 1, 1, 1)),
        EQUAL_WEIGHTS, VERDICT);

    assertThat(result.passed()).isTrue();
    assertThat(result.maxCaseFinalError()).isEqualByComparingTo(new BigDecimal("1.0000"));
  }

  @Test
  void verdictD_rejectsSystematicBiasOfEightBecauseOfTheMean() {
    var result = CalibrationMetrics.assess(
        List.of(uniform(8), uniform(8), uniform(8)), EQUAL_WEIGHTS, VERDICT);

    assertThat(result.maeFinal()).isEqualByComparingTo(new BigDecimal("8.0000"));
    assertThat(result.maxCaseFinalError()).isEqualByComparingTo(new BigDecimal("8.0000"));
    assertThat(result.maxIndividualError()).isEqualTo(8);
    assertThat(result.passed()).isFalse();
  }

  @Test
  void verdictD_rejectsOneAtypicalCaseEvenWithAcceptableMean() {
    var cases = List.of(uniform(0), uniform(0), uniform(0), uniform(0), uniform(15));

    var result = CalibrationMetrics.assess(cases, EQUAL_WEIGHTS, VERDICT);

    assertThat(result.maeFinal()).isEqualByComparingTo(new BigDecimal("3.0000"));
    assertThat(result.maxCaseFinalError()).isEqualByComparingTo(new BigDecimal("15.0000"));
    assertThat(result.maxIndividualError()).isEqualTo(15);
    assertThat(result.passed()).isFalse();
  }

  @Test
  void verdictD_rejectsOneDimensionOffByTwentyFiveEvenWithAcceptableMean() {
    var cases = List.of(uniform(0), uniform(0), uniform(0), uniform(0), shifted(25, 0, 0, 0, 0));

    var result = CalibrationMetrics.assess(cases, EQUAL_WEIGHTS, VERDICT);

    assertThat(result.maeFinal()).isEqualByComparingTo(new BigDecimal("1.0000"));
    assertThat(result.maxCaseFinalError()).isEqualByComparingTo(new BigDecimal("5.0000"));
    assertThat(result.maxIndividualError()).isEqualTo(25);
    assertThat(result.passed()).isFalse();
  }

  @Test
  void verdictD_approvesUniformBiasOfThree() {
    var result = CalibrationMetrics.assess(
        List.of(uniform(3), uniform(3), uniform(3)), EQUAL_WEIGHTS, VERDICT);

    assertThat(result.maeFinal()).isEqualByComparingTo(new BigDecimal("3.0000"));
    assertThat(result.passed()).isTrue();
  }

  @Test
  void verdictD_dynamicApprovesNoiseOfTwoPoints() {
    var human = Collections.nCopies(3, dynamicHuman());
    var model = List.of(dynamicModel(2, -2, 2, -2, 2), dynamicModel(-2, 2, -2, 2, -2),
        dynamicModel(1, 1, 1, 1, 1));

    var result = CalibrationMetrics.assessDynamic(human, model, DYNAMIC_WEIGHTS, VERDICT);

    assertThat(result.passed()).isTrue();
    assertThat(result.maxCaseFinalError()).isEqualByComparingTo(new BigDecimal("1.0000"));
  }

  @Test
  void verdictD_dynamicRejectsSystematicBiasOfEight() {
    var human = Collections.nCopies(3, dynamicHuman());
    var model = Collections.nCopies(3, dynamicModel(8, 8, 8, 8, 8));

    var result = CalibrationMetrics.assessDynamic(human, model, DYNAMIC_WEIGHTS, VERDICT);

    assertThat(result.maeFinal()).isEqualByComparingTo(new BigDecimal("8.0000"));
    assertThat(result.maxCaseFinalError()).isEqualByComparingTo(new BigDecimal("8.0000"));
    assertThat(result.passed()).isFalse();
  }

  @Test
  void verdictD_dynamicRejectsOneAtypicalCase() {
    var human = Collections.nCopies(5, dynamicHuman());
    var model = List.of(dynamicModel(0, 0, 0, 0, 0), dynamicModel(0, 0, 0, 0, 0),
        dynamicModel(0, 0, 0, 0, 0), dynamicModel(0, 0, 0, 0, 0), dynamicModel(15, 15, 15, 15, 15));

    var result = CalibrationMetrics.assessDynamic(human, model, DYNAMIC_WEIGHTS, VERDICT);

    assertThat(result.maeFinal()).isEqualByComparingTo(new BigDecimal("3.0000"));
    assertThat(result.maxCaseFinalError()).isEqualByComparingTo(new BigDecimal("15.0000"));
    assertThat(result.passed()).isFalse();
  }

  @Test
  void verdictD_dynamicRejectsOneDimensionOffByTwentyFive() {
    var human = Collections.nCopies(5, dynamicHuman());
    var model = List.of(dynamicModel(0, 0, 0, 0, 0), dynamicModel(0, 0, 0, 0, 0),
        dynamicModel(0, 0, 0, 0, 0), dynamicModel(0, 0, 0, 0, 0), dynamicModel(25, 0, 0, 0, 0));

    var result = CalibrationMetrics.assessDynamic(human, model, DYNAMIC_WEIGHTS, VERDICT);

    assertThat(result.maeFinal()).isEqualByComparingTo(new BigDecimal("1.0000"));
    assertThat(result.maxCaseFinalError()).isEqualByComparingTo(new BigDecimal("5.0000"));
    assertThat(result.maxIndividualError()).isEqualTo(25);
    assertThat(result.passed()).isFalse();
  }

  @Test
  void verdictD_dynamicApprovesUniformBiasOfThree() {
    var human = Collections.nCopies(3, dynamicHuman());
    var model = Collections.nCopies(3, dynamicModel(3, 3, 3, 3, 3));

    assertThat(CalibrationMetrics.assessDynamic(human, model, DYNAMIC_WEIGHTS, VERDICT).passed())
        .isTrue();
  }
}
