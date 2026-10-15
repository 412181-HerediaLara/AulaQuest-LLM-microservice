package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import java.util.Objects;
import java.util.UUID;

public record CourseBaseline(UUID id, UUID courseId, UUID calibrationRunId, UUID rubricVersionId,
    UUID goldenSetVersionId, String profileHash) {
  /** Validates identity references. */
  public CourseBaseline {
    Objects.requireNonNull(id); Objects.requireNonNull(courseId); Objects.requireNonNull(calibrationRunId);
    Objects.requireNonNull(rubricVersionId); Objects.requireNonNull(goldenSetVersionId);
  }
}
