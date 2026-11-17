package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class CalibrationRepetitionPropertiesTest {

  @Test
  void theUnstableSpreadDefaultsToFifteen() {
    assertThat(new CalibrationRepetitionProperties(3).unstableSpread()).isEqualTo(15);
  }

  @Test
  void theUnstableSpreadAcceptsTheRangeEdgesAndRejectsOutsideIt() {
    assertThat(new CalibrationRepetitionProperties(3, 1).unstableSpread()).isEqualTo(1);
    assertThat(new CalibrationRepetitionProperties(3, 100).unstableSpread()).isEqualTo(100);
    assertThatThrownBy(() -> new CalibrationRepetitionProperties(3, 0))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("llm.calibration.unstable-spread");
    assertThatThrownBy(() -> new CalibrationRepetitionProperties(3, 101))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("llm.calibration.unstable-spread");
  }

  @Test
  void repetitionsStillMustBeBetweenOneAndFive() {
    assertThatThrownBy(() -> new CalibrationRepetitionProperties(6, 15))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("llm.calibration.repetitions");
  }

  @Test
  void parallelRepetitionsDefaultToFiveAndAcceptOneToFive() {
    assertThat(new CalibrationRepetitionProperties(3).parallelRepetitions()).isEqualTo(5);
    assertThat(new CalibrationRepetitionProperties(3, 15).parallelRepetitions()).isEqualTo(5);
    assertThat(new CalibrationRepetitionProperties(3, 15, 1).parallelRepetitions()).isEqualTo(1);
    assertThat(new CalibrationRepetitionProperties(5, 15, 5).parallelRepetitions()).isEqualTo(5);
    assertThatThrownBy(() -> new CalibrationRepetitionProperties(3, 15, 0))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("parallel-repetitions");
    assertThatThrownBy(() -> new CalibrationRepetitionProperties(3, 15, 6))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("parallel-repetitions");
  }

  @Test
  void theBinderDefaultsAreFiveRepetitionsInParallel() {
    var defaults = new org.springframework.boot.context.properties.bind.Binder(
        new org.springframework.boot.context.properties.source.MapConfigurationPropertySource())
        .bindOrCreate("llm.calibration", CalibrationRepetitionProperties.class);
    assertThat(defaults.repetitions()).isEqualTo(5);
    assertThat(defaults.parallelRepetitions()).isEqualTo(5);
    assertThat(defaults.maxOutputTokens()).isEqualTo(4096);
  }

  @Test
  void maxOutputTokensAcceptsTheRangeEdgesAndRejectsOutsideIt() {
    assertThat(new CalibrationRepetitionProperties(3).maxOutputTokens()).isEqualTo(4096);
    assertThat(new CalibrationRepetitionProperties(3, 15, 5).maxOutputTokens()).isEqualTo(4096);
    assertThat(new CalibrationRepetitionProperties(3, 15, 5, 512).maxOutputTokens()).isEqualTo(512);
    assertThat(new CalibrationRepetitionProperties(3, 15, 5, 16_384).maxOutputTokens()).isEqualTo(16_384);
    assertThatThrownBy(() -> new CalibrationRepetitionProperties(3, 15, 5, 511))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("max-output-tokens");
    assertThatThrownBy(() -> new CalibrationRepetitionProperties(3, 15, 5, 16_385))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("max-output-tokens");
  }

  @Test
  void parallelCasesDefaultsToFiveAndAcceptsOneToTen() {
    assertThat(new CalibrationRepetitionProperties(3).parallelCases()).isEqualTo(5);
    assertThat(new CalibrationRepetitionProperties(3, 15, 5, 4096).parallelCases()).isEqualTo(5);
    assertThat(new CalibrationRepetitionProperties(3, 15, 5, 4096, 1).parallelCases()).isEqualTo(1);
    assertThat(new CalibrationRepetitionProperties(3, 15, 5, 4096, 10).parallelCases()).isEqualTo(10);
  }

  @Test
  void parallelCasesOutsideOneToTenIsRejected() {
    assertThatThrownBy(() -> new CalibrationRepetitionProperties(3, 15, 5, 4096, 0))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("parallel-cases");
    assertThatThrownBy(() -> new CalibrationRepetitionProperties(3, 15, 5, 4096, 11))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("parallel-cases");
  }
}
