package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CalibrationVerdictTest {
  private static final CalibrationVerdict.Worst PROGRESSION_CASE_1 =
      new CalibrationVerdict.Worst(1, "PROGRESSION", 30);
  private static final Thresholds TEST_THRESHOLDS = new Thresholds(new BigDecimal("5"), 10, 10);
  private static final BigDecimal NO_CASE_DEVIATION = BigDecimal.ZERO;

  private static String explain(String model, BigDecimal mae, int maxError,
      CalibrationVerdict.Worst worst) {
    return CalibrationVerdict.explain(model, mae, maxError, NO_CASE_DEVIATION, worst, TEST_THRESHOLDS);
  }

  @Test
  void theMessageQuotesTheThresholdsThatDecidedTheRun() {
    var limits = new Thresholds(new BigDecimal("2.5"), 9, 7);

    String detail = CalibrationVerdict.explain("m", new BigDecimal("3"), 8, NO_CASE_DEVIATION, null, limits);

    assertThat(detail).contains("(máximo 2.5)").contains("(máximo 7)");
    assertThat(CalibrationVerdict.explain("m", new BigDecimal("2"), 7, NO_CASE_DEVIATION, null, limits))
        .isNull();
  }

  @Test
  void passingRunNeedsNoExplanation() {
    assertThat(explain("gpt-4o", new BigDecimal("5.0000"), 10, null)).isNull();
  }

  @Test
  void explainsWhenOnlyTheIndividualErrorFails() {
    String detail =
        explain("gpt-4o-mini", new BigDecimal("3.9000"), 30, PROGRESSION_CASE_1);

    assertThat(detail)
        .isEqualTo(
            "El modelo gpt-4o-mini no alcanzó la precisión requerida: en el caso 1,"
                + " dimensión Progresión, se alejó 30 puntos (máximo 10)."
                + " Cambiá de modelo o mejorá la rúbrica y el Golden Set.");
  }

  @Test
  void explainsWhenOnlyTheFinalScoreOfOneCaseFails() {
    String detail = CalibrationVerdict.explain("m", new BigDecimal("1"), 0,
        new BigDecimal("15.0000"), null, TEST_THRESHOLDS);

    assertThat(detail)
        .isEqualTo(
            "El modelo m no alcanzó la precisión requerida: la nota final de un caso se alejó"
                + " 15,0 puntos (máximo 10). Cambiá de modelo o mejorá la rúbrica y el Golden Set.");
  }

  @Test
  void aCaseWithinItsFinalScoreLimitIsNotMentioned() {
    assertThat(CalibrationVerdict.explain("m", new BigDecimal("1"), 10,
        new BigDecimal("9.9999"), null, TEST_THRESHOLDS)).isNull();
  }

  @Test
  void explainsWhenOnlyTheMaeFails() {
    String detail = explain("m", new BigDecimal("7.2500"), 10, null);

    assertThat(detail)
        .contains("en promedio se desvió 7,3 puntos del criterio docente (máximo 5)")
        .doesNotContain("se alejó")
        .endsWith("Cambiá de modelo o mejorá la rúbrica y el Golden Set.");
  }

  @Test
  void explainsWhenBothThresholdsFail() {
    String detail = explain("m", new BigDecimal("8.0000"), 40,
        new CalibrationVerdict.Worst(3, "CUSTOM", 40));

    assertThat(detail)
        .contains("se desvió 8,0 puntos del criterio docente (máximo 5) y en el caso 3, dimensión"
            + " CUSTOM, se alejó 40 puntos (máximo 10)");
  }

  @Test
  void omitsTheLocationWhenItIsUnknownOrDoesNotMatchTheMaximum() {
    assertThat(explain("m", new BigDecimal("1"), 30, null))
        .contains("una dimensión se alejó 30 puntos")
        .doesNotContain("en el caso");
    assertThat(explain("m", new BigDecimal("1"), 30,
        new CalibrationVerdict.Worst(1, "CLARITY", 20)))
        .doesNotContain("en el caso");
  }

  @Test
  void blankModelAndLongModelAreHandled() {
    assertThat(explain(null, new BigDecimal("9"), 10, null))
        .startsWith("El modelo no alcanzó la precisión requerida");
    assertThat(explain(" ", new BigDecimal("9"), 10, null))
        .startsWith("El modelo no alcanzó la precisión requerida");
    String detail = explain("x".repeat(200), new BigDecimal("9"), 30,
        PROGRESSION_CASE_1);
    assertThat(detail).hasSizeLessThanOrEqualTo(280).endsWith("Golden Set.");
  }

  @Test
  void theAdviceSurvivesWhenAllThreeCriteriaFailAndTheTextIsTooLong() {
    var worst = new CalibrationVerdict.Worst(12, "D".repeat(300), 40);

    String detail = CalibrationVerdict.explain("m".repeat(200), new BigDecimal("8"), 40,
        new BigDecimal("15"), worst, TEST_THRESHOLDS);

    assertThat(detail)
        .hasSizeLessThanOrEqualTo(280)
        .contains("en promedio se desvió 8,0 puntos", "la nota final de un caso se alejó 15,0")
        .endsWith("… Cambiá de modelo o mejorá la rúbrica y el Golden Set.");
  }

  @Test
  void neverExceedsTheColumnLength() {
    var worst = new CalibrationVerdict.Worst(1, "D".repeat(300), 30);

    assertThat(explain("m", new BigDecimal("9"), 30, worst)).hasSize(280);
  }

  @Test
  void findsTheLargestDeviationAcrossCases() {
    var human = List.of(Map.of("A", 90, "B", 90), Map.of("A", 60, "B", 60));
    var model = List.of(Map.of("A", 90, "B", 60), Map.of("A", 25, "B", 60));

    assertThat(CalibrationVerdict.worst(human, model))
        .isEqualTo(new CalibrationVerdict.Worst(2, "A", 35));
  }

  @Test
  void worstIsNullWithoutComparableData() {
    assertThat(CalibrationVerdict.worst(List.of(), List.of())).isNull();
  }

  @Test
  void aMissingModelScoreCountsAsNoDeviation() {
    var worst = CalibrationVerdict.worst(List.of(Map.of("A", 90)), List.of(Map.of("B", 10)));

    assertThat(worst).isEqualTo(new CalibrationVerdict.Worst(1, "A", 0));
  }

  @Test
  void neverUsesInternalJargon() {
    var cases = List.of(
        explain("m", new BigDecimal("3.9"), 30, PROGRESSION_CASE_1),
        explain("m", new BigDecimal("7.5"), 10, null),
        explain("m", new BigDecimal("8"), 40, PROGRESSION_CASE_1),
        CalibrationVerdict.explain("m", BigDecimal.ONE, 0, new BigDecimal("15"), null, TEST_THRESHOLDS));

    assertThat(cases).allSatisfy(detail -> assertThat(detail).doesNotContain("PAR-14", "PAR14", "MAE"));
  }
}
