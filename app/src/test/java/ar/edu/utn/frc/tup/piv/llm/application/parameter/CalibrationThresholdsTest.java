package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationThresholdsTest {
  private final CalibrationThresholds thresholds = new CalibrationThresholds(
      new CalibrationVerdictProperties(new BigDecimal("4"), 9, 12));
  private final Thresholds configured = new Thresholds(new BigDecimal("4"), 9, 12);

  @Test
  void aCourseRunUsesTheConfiguredValues() {
    UUID course = UUID.randomUUID();

    assertThat(thresholds.forRun(course)).isEqualTo(configured);
    assertThat(thresholds.current(course)).isEqualTo(configured);
  }

  @Test
  void anInstitutionalRunUsesTheSameConfiguredValues() {
    assertThat(thresholds.forInstitutionalRun()).isEqualTo(configured);
  }

  @Test
  void theValuesDoNotDependOnTheCourseOrOnBackoffice() {
    assertThat(thresholds.forRun(null)).isEqualTo(configured);
    assertThat(thresholds.forRun(UUID.randomUUID())).isEqualTo(thresholds.forRun(null));
  }
}
