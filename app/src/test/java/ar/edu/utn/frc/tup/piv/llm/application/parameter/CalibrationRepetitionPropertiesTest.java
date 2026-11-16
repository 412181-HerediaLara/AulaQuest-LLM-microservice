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
}
