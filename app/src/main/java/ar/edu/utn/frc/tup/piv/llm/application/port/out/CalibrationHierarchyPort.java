package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeOverlay;
import java.util.Map;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.Optional;
import java.util.UUID;

/** Persistence boundary for immutable course baselines and challenge overlays. */
public interface CalibrationHierarchyPort {
  /**
   * @param baseline baseline to persist
   * @param caller authenticated actor
   * @return persisted baseline
   */
  CourseBaseline saveBaseline(CourseBaseline baseline, CallerIdentity caller);
  /**
   * @param overlay overlay to persist
   * @param caller authenticated actor
   * @return persisted overlay
   */
  ChallengeOverlay saveOverlay(ChallengeOverlay overlay, CallerIdentity caller);
  /** Fails when an operation has no authenticated actor.
   * @param overlay overlay to persist
   * @return never returns
   */
  default ChallengeOverlay saveOverlay(ChallengeOverlay overlay) {
    throw CatalogCodes.calibrationConflict(CatalogCodes.CALIBRATION_CALLER_NOT_FOUND, Map.of());
  }
  /** @param courseId course partition
   * @param runId run identifier
   * @return baseline
   */
  Optional<CourseBaseline> findBaseline(UUID courseId, UUID runId);
  /** @param courseId course partition
   * @param challengeId challenge identifier
   * @return overlay
   */
  Optional<ChallengeOverlay> findOverlay(UUID courseId, UUID challengeId);
  /** @param courseId course partition
   * @param goldenSetVersionId Golden Set version to check
   * @return whether that version is published and belongs to the course
   */
  default boolean isPublishedCourseGoldenSet(UUID courseId, UUID goldenSetVersionId) {
    return false;
  }
  /** @param courseId course partition
   * @param baselineId course baseline
   * @return the Golden Set version the baseline was calibrated with
   */
  default Optional<UUID> findBaselineGoldenSet(UUID courseId, UUID baselineId) {
    return Optional.empty();
  }
}
