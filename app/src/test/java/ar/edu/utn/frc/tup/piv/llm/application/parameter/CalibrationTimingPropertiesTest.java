package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class CalibrationTimingPropertiesTest {

  @Test
  void defaultsAreThirtySecondsPerCallAndTenMinutesPerRun() {
    var defaults = CalibrationTimingProperties.defaults();

    assertThat(defaults.callTimeoutMs()).isEqualTo(90_000);
    assertThat(defaults.timeBudgetMs()).isEqualTo(1_200_000L);
    assertThat(defaults.callTimeout()).isEqualTo(Duration.ofSeconds(90));
    assertThat(defaults.timeBudget()).isEqualTo(Duration.ofMinutes(20));
  }

  @Test
  void callTimeoutAcceptsTheRangeEdgesAndRejectsOutsideIt() {
    assertThat(new CalibrationTimingProperties(1_000, 600_000L).callTimeoutMs()).isEqualTo(1_000);
    assertThat(new CalibrationTimingProperties(120_000, 600_000L).callTimeoutMs()).isEqualTo(120_000);
    assertThatThrownBy(() -> new CalibrationTimingProperties(999, 600_000L))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("llm.calibration.call-timeout-ms");
    assertThatThrownBy(() -> new CalibrationTimingProperties(120_001, 600_000L))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("llm.calibration.call-timeout-ms");
  }

  @Test
  void timeBudgetAcceptsTheRangeEdgesAndRejectsOutsideIt() {
    assertThat(new CalibrationTimingProperties(30_000, 60_000L).timeBudgetMs()).isEqualTo(60_000L);
    assertThat(new CalibrationTimingProperties(30_000, 3_600_000L).timeBudgetMs()).isEqualTo(3_600_000L);
    assertThatThrownBy(() -> new CalibrationTimingProperties(30_000, 59_999L))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("llm.calibration.time-budget-ms");
    assertThatThrownBy(() -> new CalibrationTimingProperties(30_000, 3_600_001L))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("llm.calibration.time-budget-ms");
  }
}
