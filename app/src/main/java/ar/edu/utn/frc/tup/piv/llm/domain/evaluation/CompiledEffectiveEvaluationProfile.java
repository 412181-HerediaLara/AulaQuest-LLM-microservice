package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.util.Objects;
import java.util.UUID;

/** Canonical immutable Fase 10 profile ready to snapshot and evaluate.
 * @param courseId course/cohort partition
 * @param profileVersion compiler, policy and output schema versions
 * @param profileHash lowercase SHA-256 hash of canonical content
 * @param canonicalContent canonical JSON persisted as the profile snapshot
 */
public record CompiledEffectiveEvaluationProfile(
    UUID courseId,
    String profileVersion,
    String profileHash,
    String canonicalContent) {
  /** Validates that the compiled profile contains a valid hash and identity. */
  public CompiledEffectiveEvaluationProfile {
    Objects.requireNonNull(courseId);
    if (profileVersion == null || profileVersion.isBlank()
        || profileHash == null || !profileHash.matches("[0-9a-f]{64}")
        || canonicalContent == null || canonicalContent.isBlank()) {
      throw new IllegalArgumentException("compiled profile fields are invalid");
    }
  }
}
