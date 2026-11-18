package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

// Error de una dimensión de la rúbrica global en un caso del Golden Set; unstable
// indica si el caso completo quedó inestable entre sus repeticiones.
public record DimensionMetric(
    UUID runId,
    UUID caseId,
    String dimension,
    BigDecimal humanScore,
    BigDecimal modelScore,
    BigDecimal absoluteError,
    BigDecimal threshold,
    boolean unstable,
    ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamDimensionOutcome team) {
  /** Valida que ningún componente falte. */
  public DimensionMetric {
    Objects.requireNonNull(runId);
    Objects.requireNonNull(caseId);
    Objects.requireNonNull(dimension);
    Objects.requireNonNull(humanScore);
    Objects.requireNonNull(modelScore);
    Objects.requireNonNull(absoluteError);
    Objects.requireNonNull(threshold);
  }
}
