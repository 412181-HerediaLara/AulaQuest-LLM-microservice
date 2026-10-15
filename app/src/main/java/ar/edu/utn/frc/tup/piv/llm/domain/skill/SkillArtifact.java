package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import java.time.Instant;
import java.util.UUID;

/** Stable identity of a versioned skill family.
 * @param artifactId immutable family identifier
 * @param skillKey compatibility key
 * @param artifactType artifact format
 * @param createdAt creation timestamp
 */
public record SkillArtifact(UUID artifactId, String skillKey, String artifactType, Instant createdAt) {
  /** Validates the artifact identity.
   * @param artifactId immutable family identifier
   * @param skillKey compatibility key
   * @param artifactType artifact format
   * @param createdAt creation timestamp */
  public SkillArtifact {
    if (artifactId == null || skillKey == null || skillKey.isBlank()) {
      throw new IllegalArgumentException("Skill artifact identity is required");
    }
    if (artifactType == null || artifactType.isBlank()) {
      throw new IllegalArgumentException("Skill artifact type is required");
    }
    if (createdAt == null) {
      createdAt = Instant.EPOCH;
    }
  }
}
