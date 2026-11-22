package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.configuration.CalibrationVerdictConfiguration;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class CalibrationVerdictLevelsPropertiesTest {

  private static ApplicationContextRunner context() {
    return new ApplicationContextRunner().withUserConfiguration(CalibrationVerdictConfiguration.class);
  }

  @Test
  void theModeIsPointsByDefaultAndCarriesNoLevelRule() {
    context().run(context -> {
      var properties = context.getBean(CalibrationVerdictProperties.class);

      assertThat(properties.mode()).isEqualTo(CalibrationVerdictProperties.Mode.POINTS);
      assertThat(properties.thresholds().levels()).isNull();
      assertThat(properties.levels().minAgreement()).isEqualByComparingTo("0.80");
      assertThat(properties.levels().maxLevelDistance()).isEqualTo(1);
      assertThat(properties.levels().maxCaseFinalError()).isEqualTo(15);
    });
  }

  @Test
  void levelsModeComesFromTheConfiguredKeys() {
    context()
        .withPropertyValues(
            "llm.calibration.verdict.mode=levels",
            "llm.calibration.verdict.levels.min-agreement=0.7",
            "llm.calibration.verdict.levels.max-level-distance=2",
            "llm.calibration.verdict.levels.max-case-final-error=12")
        .run(context -> {
          var rule = context.getBean(CalibrationVerdictProperties.class).thresholds().levels();

          assertThat(rule.minAgreement()).isEqualByComparingTo("0.7");
          assertThat(rule.maxLevelDistance()).isEqualTo(2);
          assertThat(rule.maxCaseFinalError()).isEqualTo(12);
        });
  }

  @Test
  void levelValuesOutOfRangeAreRejected() {
    assertThatThrownBy(() -> new CalibrationVerdictProperties.Levels(new BigDecimal("1.5"), 1, 15))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CalibrationVerdictProperties.Levels(new BigDecimal("-0.1"), 1, 15))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CalibrationVerdictProperties.Levels(null, 11, 15))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CalibrationVerdictProperties.Levels(null, 1, 101))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new CalibrationVerdictProperties.Levels(null, 1, 15).minAgreement()).isEqualByComparingTo("0.80");
  }

  @Test
  void aNullModeOrLevelsBuiltDirectlyJudgesByPoints() {
    var properties = new CalibrationVerdictProperties(null, 10, 20, null, null);

    assertThat(properties.thresholds().levels()).isNull();
  }
}
