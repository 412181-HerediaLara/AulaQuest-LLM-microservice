package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import java.time.Instant;
import java.util.UUID;

/** Immutable Markdown version belonging to a skill artifact.
 * @param skillVersionId immutable version identifier
 * @param artifactId owning artifact
 * @param versionNumber family version number
 * @param contentMarkdown validated Markdown
 * @param contentHash SHA-256 content hash
 * @param state lifecycle state
 * @param createdByUserId author identifier
 * @param createdAt creation timestamp
 * @param publishedAt publication timestamp
 * @param sourceSkillVersionId source for a clone, when applicable
 */
@SuppressWarnings("PMD.CommentSize")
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
  /** Validates immutable version invariants.
   * @param skillVersionId immutable version identifier
   * @param artifactId owning artifact
   * @param versionNumber family version number
   * @param contentMarkdown validated Markdown
   * @param contentHash SHA-256 content hash
   * @param state lifecycle state
   * @param createdByUserId author identifier
   * @param createdAt creation timestamp
   * @param publishedAt publication timestamp
   * @param sourceSkillVersionId source for a clone, when applicable */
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
