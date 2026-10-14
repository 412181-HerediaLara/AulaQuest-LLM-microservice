package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Persistence boundary for auditable, version-exact skill usage facts. */
@SuppressWarnings("PMD.CommentSize")
public interface SkillUsagePort {
  /** @param usage auditable usage fact
   */
  void recordUsage(Usage usage);

  /** @param courseId course/cohort partition key
   * @param challengeId optional challenge filter
   * @param skillVersionId optional exact-version filter
   * @return persisted usage facts in newest-first order
   */
  default List<Usage> findUsage(UUID courseId, UUID challengeId, UUID skillVersionId) {
    return List.of();
  }

  /** Usage fact whose cohort partition is intentionally named courseId for compatibility.
   * @param skillVersionId exact version identifier
   * @param courseId course/cohort partition key
   * @param challengeId optional challenge identifier
   * @param calibrationRunId optional calibration identifier
   * @param attemptId optional attempt identifier
   * @param usageKind usage category
   * @param snapshotHash hash of used snapshot
   * @param usedAt usage timestamp
   * @param requestId request correlation identifier
   * @param traceparent W3C trace context
   */
  record Usage(
      UUID skillVersionId,
      UUID courseId,
      UUID challengeId,
      UUID calibrationRunId,
      UUID attemptId,
      String usageKind,
      String snapshotHash,
      Instant usedAt,
      String requestId,
      String traceparent) {
  }
}
