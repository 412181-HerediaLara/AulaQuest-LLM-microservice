package ar.edu.utn.frc.tup.piv.llm.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Input boundary for course-scoped skill usage history. */
public interface SkillUsageQueryUseCase {
  /** Page size applied when the caller does not send one. */
  int DEFAULT_LIMIT = 100;
  /** Maximum page size accepted. */
  int MAX_LIMIT = 500;

  /** Returns only usage visible in the requested course partition.
   * @param query query filters
   * @return safe usage projections
   */
  List<UsageView> find(UsageQuery query);

  /** Query filters supplied by the web adapter.
   * @param courseId course/cohort partition
   * @param challengeId optional challenge
   * @param skillVersionId optional exact version
   * @param includeHistorical include legacy history
   * @param actorId caller identifier
   * @param limit page size; null applies {@link #DEFAULT_LIMIT}
   * @param offset rows skipped (newest first); null means 0
   */
  record UsageQuery(UUID courseId, UUID challengeId, UUID skillVersionId,
                    boolean includeHistorical, UUID actorId, Integer limit, Integer offset) { }

  record UsageView(
      UUID skillVersionId,
      UUID courseId,
      UUID challengeId,
      UUID calibrationRunId,
      UUID attemptId,
      String usageKind,
      String snapshotHash,
      Instant usedAt) { }
}
