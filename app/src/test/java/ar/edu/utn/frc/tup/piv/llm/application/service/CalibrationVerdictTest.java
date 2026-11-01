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
  private static final Thresholds TEST_THRESHOLDS = new Thresholds(new BigDecimal("5"), 10);

  private static String explain(String model, BigDecimal mae, int maxError,
      CalibrationVerdict.Worst worst) {
    return CalibrationVerdict.explain(model, mae, maxError, worst, TEST_THRESHOLDS);
  }

  @Test
  void theMessageQuotesTheThresholdsThatDecidedTheRun() {
    var limits = new Thresholds(new BigDecimal("2.5"), 7);

    String detail = CalibrationVerdict.explain("m", new BigDecimal("3"), 8, null, limits);

    assertThat(detail).contains("(máximo 2.5)").contains("(máximo 7)");
    assertThat(CalibrationVerdict.explain("m", new BigDecimal("2"), 7, null, limits)).isNull();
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
            "El modelo gpt-4o-mini no alcanzó la precisión requerida: en promedio se desvió 3,9"
                + " puntos del criterio docente, dentro del máximo de 5, pero en el caso 1,"
                + " dimensión Progresión, se alejó 30 puntos (máximo 10)."
                + " Cambiá de modelo o mejorá la rúbrica y el Golden Set.");
  }

  @Test
  void explainsWhenOnlyTheMaeFails() {
    String detail = explain("m", new BigDecimal("7.2500"), 10, null);

    assertThat(detail)
        .contains("en promedio se desvió 7,3 puntos del criterio docente (máximo 5)")
        .contains("ningún caso se alejó más de 10")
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
        explain("m", new BigDecimal("8"), 40, PROGRESSION_CASE_1));

    assertThat(cases).allSatisfy(detail -> assertThat(detail).doesNotContain("PAR-14", "PAR14", "MAE"));
  }
}
