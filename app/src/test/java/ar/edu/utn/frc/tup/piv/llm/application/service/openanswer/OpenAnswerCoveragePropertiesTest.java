package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OpenAnswerCoveragePropertiesTest {

  @Test
  void theNegationAndTheWeightsRunOnlyWhenTurnedOn() {
    assertThat(new OpenAnswerCoverageProperties(null, null).negates()).isFalse();
    assertThat(new OpenAnswerCoverageProperties(null, null).weighs()).isFalse();
    assertThat(new OpenAnswerCoverageProperties(false, false).negates()).isFalse();
    assertThat(new OpenAnswerCoverageProperties(true, false).negates()).isTrue();
    assertThat(new OpenAnswerCoverageProperties(false, true).weighs()).isTrue();
  }

  // Registro 2026-11-19: el ajuste por largo, con sus valores por defecto y sin aceptar valores sin sentido.
  @Test
  void theLengthAdjustmentHasItsDefaultsAndRejectsMeaninglessValues() {
    var defaults = new OpenAnswerCoverageProperties(true, false, true, null, null);
    var custom = new OpenAnswerCoverageProperties(true, false, true, 20, 0.5);

    assertThat(defaults.adjustsToLength()).isTrue();
    assertThat(defaults.longReferenceTermsOrDefault()).isEqualTo(OpenAnswerCoverageProperties.DEFAULT_LONG_REFERENCE_TERMS);
    assertThat(defaults.minLengthFactorOrDefault()).isEqualTo(OpenAnswerCoverageProperties.DEFAULT_MIN_LENGTH_FACTOR);
    assertThat(custom.longReferenceTermsOrDefault()).isEqualTo(20);
    assertThat(custom.minLengthFactorOrDefault()).isEqualTo(0.5);
    assertThat(new OpenAnswerCoverageProperties(true, false).adjustsToLength()).isFalse();
    org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
        .isThrownBy(() -> new OpenAnswerCoverageProperties(true, false, true, 0, null));
    org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
        .isThrownBy(() -> new OpenAnswerCoverageProperties(true, false, true, null, 0.0));
    org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
        .isThrownBy(() -> new OpenAnswerCoverageProperties(true, false, true, null, 1.5));
  }
}
