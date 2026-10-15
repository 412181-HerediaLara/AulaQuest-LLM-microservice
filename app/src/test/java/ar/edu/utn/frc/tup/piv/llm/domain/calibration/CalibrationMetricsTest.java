package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Verifies metric score and error invariants. */
class CalibrationMetricsTest {
  @Test
  void acceptsZeroAndMaximumScores() {
    assertThatCode(() -> new CalibrationMetric(UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID(), BigDecimal.ZERO, BigDecimal.valueOf(100), BigDecimal.ZERO,
        BigDecimal.ZERO)).doesNotThrowAnyException();
  }

  @Test
  void rejectsScoresOutsideRangeAndNegativeError() {
    UUID run = UUID.randomUUID();
    UUID caseId = UUID.randomUUID();
    UUID criterion = UUID.randomUUID();
    assertThatThrownBy(() -> new CalibrationMetric(run, caseId, criterion,
        BigDecimal.valueOf(101), BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CalibrationMetric(run, caseId, criterion,
        BigDecimal.ONE, BigDecimal.ONE, BigDecimal.valueOf(-1), BigDecimal.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
