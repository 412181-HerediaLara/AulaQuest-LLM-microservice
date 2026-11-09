package ar.edu.utn.frc.tup.piv.llm.application.skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillUsageQueryUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillUsagePort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.UsagePage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SkillUsageQueryServiceTest {
  private final SkillUsagePort usages = mock(SkillUsagePort.class);
  private final SkillUsageQueryService service = new SkillUsageQueryService(usages);

  @Test
  void returnsDurableFactsWithRequestedFilters() {
    UUID courseId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    when(usages.findUsage(courseId, null, versionId, false, new UsagePage(null, null)))
        .thenReturn(List.of(new SkillUsagePort.Usage(
            versionId, courseId, null, null, null, "EVALUATION", "a".repeat(64), Instant.EPOCH,
            "request-1", "trace-1")));

    assertThat(service.find(new SkillUsageQueryUseCase.UsageQuery(
        courseId, null, versionId, false, UUID.randomUUID(), null)))
        .singleElement().satisfies(view -> {
          assertThat(view.skillVersionId()).isEqualTo(versionId);
          assertThat(view.usageKind()).isEqualTo("EVALUATION");
        });
  }

  @Test
  void excludesLegacyFactsUnlessRequested() {
    UUID courseId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    UsagePage page = new UsagePage(null, null);
    var legacy = List.of(new SkillUsagePort.Usage(
        versionId, courseId, null, null, null, "LEGACY_UNKNOWN", null, Instant.EPOCH,
        null, null));
    when(usages.findUsage(courseId, null, null, false, page)).thenReturn(legacy);
    when(usages.findUsage(courseId, null, null, true, page)).thenReturn(legacy);

    var query = new SkillUsageQueryUseCase.UsageQuery(
        courseId, null, null, false, UUID.randomUUID(), null);
    assertThat(service.find(query)).isEmpty();
    assertThat(service.find(new SkillUsageQueryUseCase.UsageQuery(
        courseId, null, null, true, UUID.randomUUID(), null))).hasSize(1);
    verify(usages).findUsage(courseId, null, null, false, page);
    verify(usages).findUsage(courseId, null, null, true, page);
  }

  @Test
  void requiresACourse() {
    assertThatThrownBy(() -> service.find(null))
        .isInstanceOf(SkillManagementService.SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.find(new SkillUsageQueryUseCase.UsageQuery(
        null, null, null, true, UUID.randomUUID(), null)))
        .isInstanceOf(SkillManagementService.SkillRequestInvalidException.class);
  }

  @Test
  void forwardsPageWindowToTheDurableSource() {
    UUID courseId = UUID.randomUUID();
    service.find(new SkillUsageQueryUseCase.UsageQuery(
        courseId, null, null, true, UUID.randomUUID(), new UsagePage(25, 50)));
    verify(usages).findUsage(courseId, null, null, true, new UsagePage(25, 50));
  }

  @Test
  void rejectsInvalidPageWindow() {
    UUID courseId = UUID.randomUUID();
    for (int[] bad : new int[][] {{0, 0}, {501, 0}, {10, -1}}) {
      assertThatThrownBy(() -> service.find(new SkillUsageQueryUseCase.UsageQuery(
          courseId, null, null, true, UUID.randomUUID(), new UsagePage(bad[0], bad[1]))))
          .isInstanceOf(SkillManagementService.SkillRequestInvalidException.class);
    }
  }
}
