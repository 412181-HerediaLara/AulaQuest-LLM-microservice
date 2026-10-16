package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

public record CalibrationMetric(UUID runId, UUID caseId, UUID subcriterionId, BigDecimal humanScore,
    BigDecimal modelScore, BigDecimal absoluteError, BigDecimal threshold) {
  /** Maximum score. */
  private static final int MAX_SCORE = 100;

  /** Validates score ranges. */
  public CalibrationMetric {
    Objects.requireNonNull(runId);
    Objects.requireNonNull(caseId);
    Objects.requireNonNull(subcriterionId);
    Objects.requireNonNull(humanScore);
    Objects.requireNonNull(modelScore);
    Objects.requireNonNull(absoluteError);
    Objects.requireNonNull(threshold);

    boolean scoresOutOfRange = humanScore.signum() < 0
        || humanScore.compareTo(BigDecimal.valueOf(MAX_SCORE)) > 0
        || modelScore.signum() < 0
        || modelScore.compareTo(BigDecimal.valueOf(MAX_SCORE)) > 0;
    if (scoresOutOfRange || absoluteError.signum() < 0 || threshold.signum() < 0) {
      throw new IllegalArgumentException("metric outside allowed range");
    }
  }
}
