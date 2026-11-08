package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Persistence boundary for auditable, version-exact skill usage facts. */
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

  /** @param courseId course/cohort partition key
   * @param challengeId optional challenge filter
   * @param skillVersionId optional exact-version filter
   * @param includeHistorical whether LEGACY_UNKNOWN facts are included
   * @param limit maximum rows returned
   * @param offset rows skipped
   * @return one newest-first page of persisted usage facts
   */
  default List<Usage> findUsage(UUID courseId, UUID challengeId, UUID skillVersionId,
      boolean includeHistorical, int limit, int offset) {
    return List.of();
  }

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
