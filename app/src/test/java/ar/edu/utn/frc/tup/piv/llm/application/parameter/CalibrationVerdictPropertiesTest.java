package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.configuration.CalibrationVerdictConfiguration;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class CalibrationVerdictPropertiesTest {

  private static ApplicationContextRunner context() {
    return new ApplicationContextRunner().withUserConfiguration(CalibrationVerdictConfiguration.class);
  }

  @Test
  void withoutConfigurationTheVerdictUsesFiveTenAndTwenty() {
    context().run(context -> {
      var properties = context.getBean(CalibrationVerdictProperties.class);

      assertThat(properties.maxMeanError()).isEqualByComparingTo("5");
      assertThat(properties.maxCaseFinalError()).isEqualTo(10);
      assertThat(properties.maxDimensionError()).isEqualTo(20);
      assertThat(properties.thresholds()).isEqualTo(new Thresholds(new BigDecimal("5"), 10, 20));
    });
  }

  @Test
  void theThreeValuesComeFromTheConfiguredKeys() {
    context()
        .withPropertyValues(
            "llm.calibration.verdict.max-mean-error=4.5",
            "llm.calibration.verdict.max-case-final-error=7",
            "llm.calibration.verdict.max-dimension-error=15")
        .run(context -> assertThat(context.getBean(CalibrationVerdictProperties.class).thresholds())
            .isEqualTo(new Thresholds(new BigDecimal("4.5"), 7, 15)));
  }

  @Test
  void aMissingMeanFallsBackToItsDefaultWhenBuiltDirectly() {
    assertThat(new CalibrationVerdictProperties(null, 10, 20).maxMeanError())
        .isEqualByComparingTo("5");
  }

  @Test
  void valuesOutsideZeroToOneHundredAreRejected() {
    assertThatThrownBy(() -> new CalibrationVerdictProperties(new BigDecimal("-0.1"), 10, 20))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("max-mean-error");
    assertThatThrownBy(() -> new CalibrationVerdictProperties(new BigDecimal("100.1"), 10, 20))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("max-mean-error");
    assertThatThrownBy(() -> new CalibrationVerdictProperties(BigDecimal.ONE, -1, 20))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("max-case-final-error");
    assertThatThrownBy(() -> new CalibrationVerdictProperties(BigDecimal.ONE, 10, 101))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("max-dimension-error");
  }

  @Test
  void theLimitsZeroAndOneHundredAreAccepted() {
    var properties = new CalibrationVerdictProperties(new BigDecimal("100"), 0, 100);

    assertThat(properties.thresholds()).isEqualTo(new Thresholds(new BigDecimal("100"), 0, 100));
  }

  @Test
  void aConfigurationOutOfRangeFailsToStartTheContext() {
    context()
        .withPropertyValues("llm.calibration.verdict.max-dimension-error=150")
        .run(context -> assertThat(context).hasFailed());
  }
}
