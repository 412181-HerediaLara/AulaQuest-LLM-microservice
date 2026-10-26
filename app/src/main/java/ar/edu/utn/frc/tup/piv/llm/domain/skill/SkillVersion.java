package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import java.time.Instant;
import java.util.UUID;

// Immutable Markdown version belonging to a skill artifact.
public record SkillVersion(
    UUID skillVersionId,
    UUID artifactId,
    int versionNumber,
    String contentMarkdown,
    String contentHash,
    SkillState state,
    UUID createdByUserId,
    Instant createdAt,
    Instant publishedAt,
    UUID sourceSkillVersionId) {
  /** Validates immutable version invariants. */
  public SkillVersion {
    if (skillVersionId == null || artifactId == null) {
      throw new IllegalArgumentException("Skill version identity is required");
    }
    if (versionNumber < minimumVersion()) {
      throw new IllegalArgumentException("Skill version number must be positive");
    }
    if (contentMarkdown == null || contentHash == null || contentHash.isBlank()) {
      throw new IllegalArgumentException("Skill version content is required");
    }
    if (state == null) {
      state = SkillState.AVAILABLE;
    }
    if (createdAt == null) {
      createdAt = Instant.EPOCH;
    }
  }

  /** @return first valid family version number */
  private static int minimumVersion() {
    return 1;
  }
}
