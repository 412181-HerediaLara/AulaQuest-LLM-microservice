package ar.edu.utn.frc.tup.piv.llm.application.skill;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillUsageQueryUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillUsagePort;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Course-scoped usage projection that never exposes Markdown content. */
@Service
public final class SkillUsageQueryService implements SkillUsageQueryUseCase {
  /** In-process safe usage projection. */
  private final List<UsageView> recorded;
  /** Durable usage history and exact-version attachment source. */
  private final SkillUsagePort usages;

  /** Creates the in-process usage projection.
   * @param usagesParam durable usage source
   */
  @Autowired
  public SkillUsageQueryService(SkillUsagePort usagesParam) {
    this.usages = usagesParam;
    this.recorded = new CopyOnWriteArrayList<>();
  }

  /** Compatibility constructor for isolated unit tests. */
  public SkillUsageQueryService() {
    this(usage -> { });
  }

  /** Records a projection supplied by the snapshot/application flow.
   * @param usage usage fact
   */
  public void record(SkillUsagePort.Usage usage) {
    if (usage != null) {
      recorded.add(new UsageView(usage.skillVersionId(), usage.courseId(), usage.challengeId(),
          usage.calibrationRunId(), usage.attemptId(), usage.usageKind(), usage.snapshotHash(),
          usage.usedAt() == null ? Instant.now() : usage.usedAt()));
    }
  }

  @Override
  public List<UsageView> find(UsageQuery query) {
    if (query == null || query.courseId() == null) {
      throw new SkillManagementService.SkillRequestInvalidException("El curso es obligatorio");
    }
    int limit = query.limit() == null ? DEFAULT_LIMIT : query.limit();
    int offset = query.offset() == null ? 0 : query.offset();
    if (limit < 1 || limit > MAX_LIMIT || offset < 0) {
      throw new SkillManagementService.SkillRequestInvalidException(
          "limit debe estar entre 1 y " + MAX_LIMIT + " y offset debe ser >= 0");
    }
    List<UsageView> durable = usages.findUsage(query.courseId(), query.challengeId(),
            query.skillVersionId(), query.includeHistorical(), limit, offset).stream()
        .map(this::toView)
        .toList();
    return java.util.stream.Stream.concat(durable.stream(), recorded.stream())
        .filter(view -> query.courseId().equals(view.courseId()))
        .filter(view -> query.challengeId() == null || query.challengeId().equals(view.challengeId()))
        .filter(view -> query.skillVersionId() == null
            || query.skillVersionId().equals(view.skillVersionId()))
        .filter(view -> query.includeHistorical() || !"LEGACY_UNKNOWN".equals(view.usageKind()))
        .toList();
  }

  private UsageView toView(SkillUsagePort.Usage usage) {
    return new UsageView(usage.skillVersionId(), usage.courseId(), usage.challengeId(),
        usage.calibrationRunId(), usage.attemptId(), usage.usageKind(), usage.snapshotHash(),
        usage.usedAt() == null ? Instant.EPOCH : usage.usedAt());
  }
}
