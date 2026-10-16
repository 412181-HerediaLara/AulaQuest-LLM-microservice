package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import java.util.List;
import java.util.Objects;

/** Resolved immutable profile; the legacy dimension score remains compatible.
 * @param baseline course baseline
 * @param overlay optional challenge overlay
 * @param subcriteria effective subcriteria
 * @param profileHash deterministic profile hash
 */
public record EffectiveEvaluationProfile(CourseBaseline baseline, ChallengeOverlay overlay,
    List<Subcriterion> subcriteria, String profileHash) {
  /** Validates and copies the effective criteria. */
  public EffectiveEvaluationProfile {
    Objects.requireNonNull(baseline); Objects.requireNonNull(subcriteria);
    if (profileHash == null || profileHash.isBlank()) {
      throw new IllegalArgumentException("profile hash required");
    }
    subcriteria = List.copyOf(subcriteria);
  }
}
