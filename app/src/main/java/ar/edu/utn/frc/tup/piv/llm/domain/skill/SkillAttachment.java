package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import java.time.Instant;
import java.util.UUID;

/** Versioned association between a skill and a course or challenge.
 * @param attachmentId attachment identifier
 * @param courseId course/cohort partition key
 * @param challengeId optional challenge scope
 * @param skillVersionId exact version identifier
 * @param active whether the attachment is active
 * @param executionOrder deterministic order
 * @param attachedAt creation timestamp
 * @param detachedAt detach timestamp, when inactive
 */
@SuppressWarnings("PMD.CommentSize")
public record SkillAttachment(
    UUID attachmentId,
    UUID courseId,
    UUID challengeId,
    UUID skillVersionId,
    boolean active,
    int executionOrder,
    Instant attachedAt,
    Instant detachedAt) {
  /** Validates attachment invariants.
   * @param attachmentId attachment identifier
   * @param courseId course/cohort partition key
   * @param challengeId optional challenge scope
   * @param skillVersionId exact version identifier
   * @param active whether the attachment is active
   * @param executionOrder deterministic order
   * @param attachedAt creation timestamp
   * @param detachedAt detach timestamp, when inactive */
  public SkillAttachment {
    if (attachmentId == null || courseId == null || skillVersionId == null) {
      throw new IllegalArgumentException("Skill attachment identity is required");
    }
    if (executionOrder < 0) {
      throw new IllegalArgumentException("Skill execution order cannot be negative");
    }
    if (attachedAt == null) {
      attachedAt = Instant.EPOCH;
    }
    if (active != (detachedAt == null)) {
      throw new IllegalArgumentException("Active attachments cannot have a detach timestamp");
    }
  }
}
