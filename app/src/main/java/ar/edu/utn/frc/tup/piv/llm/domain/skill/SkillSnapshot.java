package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import java.time.Instant;
import java.util.UUID;

/** Historical copy of the exact skill content used by a calibration run.
 * @param snapshotId snapshot identifier
 * @param calibrationRunId calibration run identifier
 * @param skillVersionId exact version identifier
 * @param skillKey compatibility key
 * @param versionNumber family version number
 * @param displayName historical display name
 * @param contentMarkdown snapshotted Markdown
 * @param contentHash snapshotted content hash
 * @param executionOrder deterministic order
 * @param capturedAt capture timestamp
 */
@SuppressWarnings("PMD.CommentSize")
public record SkillSnapshot(
    UUID snapshotId,
    UUID calibrationRunId,
    UUID skillVersionId,
    String skillKey,
    int versionNumber,
    String displayName,
    String contentMarkdown,
    String contentHash,
    int executionOrder,
    Instant capturedAt) {
  /** Validates snapshot invariants.
   * @param snapshotId snapshot identifier
   * @param calibrationRunId calibration run identifier
   * @param skillVersionId exact version identifier
   * @param skillKey compatibility key
   * @param versionNumber family version number
   * @param displayName historical display name
   * @param contentMarkdown snapshotted Markdown
   * @param contentHash snapshotted content hash
   * @param executionOrder deterministic order
   * @param capturedAt capture timestamp */
  public SkillSnapshot {
    if (snapshotId == null || calibrationRunId == null || skillVersionId == null) {
      throw new IllegalArgumentException("Skill snapshot identity is required");
    }
    if (skillKey == null || skillKey.isBlank() || displayName == null || displayName.isBlank()) {
      throw new IllegalArgumentException("Skill snapshot labels are required");
    }
    if (versionNumber < 1 || executionOrder < 0) {
      throw new IllegalArgumentException("Skill snapshot numbers are invalid");
    }
    if (contentMarkdown == null || contentHash == null || contentHash.isBlank()) {
      throw new IllegalArgumentException("Skill snapshot content is required");
    }
    if (capturedAt == null) {
      capturedAt = Instant.EPOCH;
    }
  }
}
