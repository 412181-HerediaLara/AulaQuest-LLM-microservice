package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

class CoverageToleranceTest {

  private static final CoverageTolerance DEFAULTS = new CoverageTolerance(0.7, 0.3, 2);

  @Test
  void upToTheLongLengthTheThresholdsDoNotChange() {
    assertThat(DEFAULTS.forTermCount(15, 15, 0.6)).isSameAs(DEFAULTS);
    assertThat(DEFAULTS.forTermCount(3, 15, 0.6)).isSameAs(DEFAULTS);
  }

  // Registro 2026-11-19: 20 términos con 15 de largo exigen 15/20 de la aceptación; el rechazo no cambia.
  @Test
  void aLongerModelAnswerLowersOnlyTheAcceptanceInProportion() {
    CoverageTolerance adjusted = DEFAULTS.forTermCount(20, 15, 0.6);

    assertThat(adjusted.acceptCoverage()).isCloseTo(0.7 * 15 / 20, within(1e-9));
    assertThat(adjusted.rejectCoverage()).isEqualTo(0.3);
    assertThat(adjusted.maxEditDistance()).isEqualTo(2);
  }

  @ParameterizedTest
  @CsvSource({"30, 0.42", "100, 0.42", "25, 0.42"})
  void theAcceptanceNeverGoesBelowTheMinimumFactor(int terms, double expected) {
    assertThat(DEFAULTS.forTermCount(terms, 15, 0.6).acceptCoverage()).isCloseTo(expected, within(1e-9));
  }

  // Con umbrales de la pregunta muy juntos, la aceptación ajustada queda al menos MIN_GAP sobre el rechazo y
  // nunca por encima de la original.
  @Test
  void theAdjustedAcceptanceStaysAboveTheRejection() {
    CoverageTolerance close = new CoverageTolerance(0.5, 0.45, 1);

    CoverageTolerance adjusted = close.forTermCount(40, 15, 0.6);

    assertThat(adjusted.acceptCoverage()).isCloseTo(0.5, within(1e-9));
    assertThat(adjusted.rejectCoverage()).isEqualTo(0.45);
    assertThat(new CoverageTolerance(0.6, 0.3, 1).forTermCount(40, 15, 0.5).acceptCoverage())
        .isCloseTo(0.3 + CoverageTolerance.MIN_GAP, within(1e-9));
  }

  @ParameterizedTest
  @CsvSource({"0, 0.6", "15, 0", "15, -0.1", "15, 1.1"})
  void aMeaninglessAdjustmentIsRejected(int longFrom, double minFactor) {
    assertThatIllegalArgumentException().isThrownBy(() -> DEFAULTS.forTermCount(30, longFrom, minFactor));
  }
}
