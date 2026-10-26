package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import java.time.Instant;
import java.util.UUID;

/** @param identity draft identifier, scope, target and owner
 * @param progress revision, lifecycle and baseline
 * @param timestamps creation, update and consumption times
 */
public record CalibrationDraft(
    DraftIdentity identity,
    DraftProgress progress,
    DraftTimestamps timestamps) {

  /** Core draft identity.
   * @param draftId persistent draft identifier
   * @param scope course and optional challenge target
   * @param targetType calibration target type
   * @param createdByUserId private draft owner
   */
  public record DraftIdentity(
      UUID draftId, DraftScope scope, TargetType targetType, UUID createdByUserId) { }

  /** Editable draft state.
   * @param revision optimistic-lock revision
   * @param state draft lifecycle state
   * @param baseline opaque baseline metadata
   */
  public record DraftProgress(long revision, CalibrationDraftState state, String baseline) { }

  /** Academic scope of the draft.
   * @param courseId course/cohort identifier
   * @param challengeId optional challenge identifier
   */
  public record DraftScope(UUID courseId, UUID challengeId) { }

  /** Lifecycle timestamps.
   * @param createdAt creation timestamp
   * @param updatedAt last update timestamp
   * @param consumedAt optional consumption timestamp
   */
  public record DraftTimestamps(Instant createdAt, Instant updatedAt, Instant consumedAt) { }

  /** Distinguishes a course calibration from a challenge overlay. */
  public enum TargetType {
    /** Calibration applies to the course. */
    COURSE,
    /** Calibration applies to a challenge within the course. */
    CHALLENGE
  }

  /** Validates persisted identity, target, revision, and lifecycle invariants. */
  public CalibrationDraft {
    if (identity == null || progress == null || timestamps == null
        || identity.draftId() == null || identity.scope() == null
        || identity.scope().courseId() == null || identity.targetType() == null
        || identity.createdByUserId() == null || progress.state() == null || progress.baseline() == null
        || timestamps.createdAt() == null || timestamps.updatedAt() == null) {
      throw new IllegalArgumentException("Calibration draft identity and state are required");
    }
    if (progress.revision() < 0) {
      throw new IllegalArgumentException("Calibration draft revision must be non-negative");
    }
    if ((identity.targetType() == TargetType.COURSE)
        != (identity.scope().challengeId() == null)) {
      throw new IllegalArgumentException("Calibration draft challenge does not match target type");
    }
    if ((progress.state() == CalibrationDraftState.CONSUMED)
        != (timestamps.consumedAt() != null)) {
      throw new IllegalArgumentException("Consumed timestamp does not match draft state");
    }
    if (timestamps.updatedAt().isBefore(timestamps.createdAt())
        || (timestamps.consumedAt() != null
            && timestamps.consumedAt().isBefore(timestamps.createdAt()))) {
      throw new IllegalArgumentException("Calibration draft timestamps are inconsistent");
    }
  }

  /** @return course/cohort identifier
   */
  public UUID courseId() {
    return identity.scope().courseId();
  }

  /** @return challenge identifier, if the draft targets a challenge
   */
  public UUID challengeId() {
    return identity.scope().challengeId();
  }

  /** @return draft creation timestamp
   */
  public Instant createdAt() {
    return timestamps.createdAt();
  }

  /** @return last update timestamp
   */
  public Instant updatedAt() {
    return timestamps.updatedAt();
  }

  /** @return consumption timestamp, if the draft was consumed
   */
  public Instant consumedAt() {
    return timestamps.consumedAt();
  }

  /** @return draft identifier
   */
  public UUID draftId() {
    return identity.draftId();
  }

  /** @return draft target type
   */
  public TargetType targetType() {
    return identity.targetType();
  }

  /** @return identifier of the draft owner
   */
  public UUID createdByUserId() {
    return identity.createdByUserId();
  }

  /** @return optimistic-lock revision
   */
  public long revision() {
    return progress.revision();
  }

  /** @return draft lifecycle state
   */
  public CalibrationDraftState state() {
    return progress.state();
  }

  /** @return opaque baseline metadata
   */
  public String baseline() {
    return progress.baseline();
  }
}
