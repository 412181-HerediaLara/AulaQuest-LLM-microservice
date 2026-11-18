package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.Optional;
import java.util.UUID;

/** Persistence boundary for immutable course baselines. */
public interface CalibrationHierarchyPort {
  /**
   * @param baseline baseline to persist
   * @param caller authenticated actor
   * @return persisted baseline
   */
  CourseBaseline saveBaseline(CourseBaseline baseline, CallerIdentity caller);
  /** @param courseId course partition
   * @param runId run identifier
   * @return baseline
   */
  Optional<CourseBaseline> findBaseline(UUID courseId, UUID runId);
}
