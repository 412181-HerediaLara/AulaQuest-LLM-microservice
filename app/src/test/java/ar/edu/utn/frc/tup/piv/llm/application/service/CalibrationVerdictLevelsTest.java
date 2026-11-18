package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationLevels;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CalibrationVerdictLevelsTest {
  private static final CalibrationLevels.Rule RULE = new CalibrationLevels.Rule(new BigDecimal("0.80"), 1, 15);

  private static CalibrationMetrics.Result result(
      String agreement, int distance, String finalError, boolean passed) {
    var outcome = new CalibrationLevels.Outcome(new BigDecimal(agreement), distance, 2, "CLARITY", 3);
    return new CalibrationMetrics.Result(
        new BigDecimal("6"), 25, new BigDecimal(finalError), passed, outcome);
  }

  @Test
  void aPassingRunNeedsNoExplanation() {
    assertThat(CalibrationVerdict.explainLevels("m", result("0.8", 1, "15", true), RULE)).isNull();
  }

  @Test
  void explainsTheLevelAgreementInPercent() {
    assertThat(CalibrationVerdict.explainLevels("m", result("0.7333", 1, "3", false), RULE))
        .isEqualTo("El modelo m no alcanzó la precisión requerida: coincidió en el nivel del docente"
            + " en el 73 % de las notas (mínimo 80 %)."
            + " Cambiá de modelo o mejorá la rúbrica y el Golden Set.");
  }

  @Test
  void explainsTheLevelDistanceAndTheWorstFinalCase() {
    assertThat(CalibrationVerdict.explainLevels("m", result("0.9", 2, "21.5", false), RULE))
        .contains("en el caso 2, dimensión Claridad, se alejó 2 niveles (máximo 1)")
        .contains("la nota final del caso 3 se alejó 21,5 puntos (máximo 15)");
  }

  @Test
  void aLongReasonIsTruncatedWithinTheDetailLimit() {
    String detail = CalibrationVerdict.explainLevels(
        "un-modelo-con-un-nombre-bastante-largo-para-el-mensaje", result("0.1", 2, "40", false), RULE);

    assertThat(detail).hasSize(280).contains("…");
  }
}
