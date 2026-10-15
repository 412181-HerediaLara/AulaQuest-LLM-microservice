package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeOverlay;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Applies a baseline rebase while preserving additive challenge overrides. */
@Service
public final class CalibrationRebaseService {
  /** Rebase conflict error code. */
  private static final String REBASE_CONFLICT = "CALIBRATION_REBASE_CONFLICT";
  /** Review state assigned after rebase. */
  private static final String REVIEW_REQUIRED = "REVIEW_REQUIRED";
  /** Hierarchy persistence boundary. */
  private final CalibrationHierarchyPort hierarchy;

  /** @param hierarchyParam hierarchy persistence */
  public CalibrationRebaseService(CalibrationHierarchyPort hierarchyParam) {
    hierarchy = Objects.requireNonNull(hierarchyParam);
  }

  /** @param courseId course partition
   * @param challengeId challenge identifier
   * @param baselineRunId baseline identifier
   * @param expectedRevision expected revision
   * @param caller authenticated actor
   * @return rebased overlay */
  public ChallengeOverlay rebase(UUID courseId, UUID challengeId, UUID baselineRunId,
      long expectedRevision, CallerIdentity caller) {
    var overlay = hierarchy.findOverlay(courseId, challengeId)
        .orElseThrow(() -> new IllegalStateException(REBASE_CONFLICT));
    if (overlay.revision() != expectedRevision) {
      throw new IllegalStateException(REBASE_CONFLICT);
    }
    var baseline = hierarchy.findBaseline(courseId, baselineRunId)
        .orElseThrow(() -> new IllegalStateException(REBASE_CONFLICT));
    return hierarchy.saveOverlay(new ChallengeOverlay(overlay.id(), courseId, challengeId,
        baseline.id(), REVIEW_REQUIRED, overlay.revision() + 1, overlay.goldenSetMode(),
        overlay.skills(), overlay.dimensions(), goldenSetAfterRebase(overlay, baseline)), caller);
  }

  // An inherited Golden Set follows the new baseline; a replaced one is the
  // teacher's choice and stays.
  private static UUID goldenSetAfterRebase(ChallengeOverlay overlay, CourseBaseline baseline) {
    return "REPLACED".equals(overlay.goldenSetMode())
        ? overlay.goldenSetVersionId() : baseline.goldenSetVersionId();
  }
}
