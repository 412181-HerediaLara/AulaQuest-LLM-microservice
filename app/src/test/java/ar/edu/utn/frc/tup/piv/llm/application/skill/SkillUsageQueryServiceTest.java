package ar.edu.utn.frc.tup.piv.llm.application.skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillUsageQueryUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillUsagePort;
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
    when(usages.findUsage(courseId, null, versionId)).thenReturn(List.of(new SkillUsagePort.Usage(
        versionId, courseId, null, null, null, "EVALUATION", "a".repeat(64), Instant.EPOCH,
        "request-1", "trace-1")));

    assertThat(service.find(new SkillUsageQueryUseCase.UsageQuery(
        courseId, null, versionId, false, UUID.randomUUID())))
        .singleElement().satisfies(view -> {
          assertThat(view.skillVersionId()).isEqualTo(versionId);
          assertThat(view.usageKind()).isEqualTo("EVALUATION");
        });
  }

  @Test
  void excludesLegacyFactsUnlessRequested() {
    UUID courseId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    when(usages.findUsage(courseId, null, null)).thenReturn(List.of(new SkillUsagePort.Usage(
        versionId, courseId, null, null, null, "LEGACY_UNKNOWN", null, Instant.EPOCH,
        null, null)));

    var query = new SkillUsageQueryUseCase.UsageQuery(
        courseId, null, null, false, UUID.randomUUID());
    assertThat(service.find(query)).isEmpty();
    assertThat(service.find(new SkillUsageQueryUseCase.UsageQuery(
        courseId, null, null, true, UUID.randomUUID()))).hasSize(1);
  }
}
