package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeOverlay;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Reads the effective course/challenge hierarchy by course partition. */
@Service
public final class CalibrationHierarchyService {
  /** Hierarchy persistence boundary. */
  private final CalibrationHierarchyPort hierarchy;

  /** @param hierarchyParam hierarchy persistence */
  public CalibrationHierarchyService(CalibrationHierarchyPort hierarchyParam) {
    hierarchy = hierarchyParam;
  }

  /** Finds a challenge overlay.
   * @param courseId course partition
   * @param challengeId challenge identifier
   * @return overlay */
  public ChallengeOverlay overlay(UUID courseId, UUID challengeId) {
    return hierarchy.findOverlay(courseId, challengeId)
        .orElseThrow(() -> new IllegalStateException("CALIBRATION_CHALLENGE_NOT_ELIGIBLE"));
  }
}
