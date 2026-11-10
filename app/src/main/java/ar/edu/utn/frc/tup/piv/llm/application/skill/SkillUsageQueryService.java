package ar.edu.utn.frc.tup.piv.llm.application.skill;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillUsageQueryUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillUsagePort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.UsagePage;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;

/** Course-scoped usage projection that never exposes Markdown content. */
@Service
public final class SkillUsageQueryService implements SkillUsageQueryUseCase {
  /** Durable usage history and exact-version attachment source. */
  private final SkillUsagePort usages;

  /** Creates the usage projection over the durable history.
   * @param usagesParam durable usage source
   */
  public SkillUsageQueryService(SkillUsagePort usagesParam) {
    this.usages = usagesParam;
  }

  @Override
  public List<UsageView> find(UsageQuery query) {
    if (query == null || query.courseId() == null) {
      throw new SkillManagementService.SkillRequestInvalidException("El curso es obligatorio");
    }
    UsagePage page = query.page() == null ? new UsagePage(null, null) : query.page();
    if (!page.isValid()) {
      throw new SkillManagementService.SkillRequestInvalidException(
          "limit debe estar entre 1 y " + UsagePage.MAX_LIMIT + " y offset debe ser >= 0");
    }
    List<UsageView> durable = usages.findUsage(query.courseId(), query.challengeId(),
            query.skillVersionId(), query.includeHistorical(), page).stream()
        .map(this::toView)
        .toList();
    return durable.stream()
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
