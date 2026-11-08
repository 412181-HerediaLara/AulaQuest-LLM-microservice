package ar.edu.utn.frc.tup.piv.llm.application.port.in;

import ar.edu.utn.frc.tup.piv.llm.domain.skill.UsagePage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Input boundary for course-scoped skill usage history. */
public interface SkillUsageQueryUseCase {
  /** Returns only usage visible in the requested course partition.
   * @param query query filters
   * @return safe usage projections
   */
  List<UsageView> find(UsageQuery query);

  /** @param courseId course/cohort partition
   * @param challengeId optional challenge
   * @param skillVersionId optional exact version
   * @param includeHistorical include legacy history
   * @param actorId caller identifier
   * @param page newest-first page window
   */
  record UsageQuery(UUID courseId, UUID challengeId, UUID skillVersionId,
                    boolean includeHistorical, UUID actorId, UsagePage page) { }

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
