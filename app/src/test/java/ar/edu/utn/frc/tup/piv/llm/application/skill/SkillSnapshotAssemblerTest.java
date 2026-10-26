package ar.edu.utn.frc.tup.piv.llm.application.skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillSnapshotPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillUsagePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SkillSnapshotAssemblerTest {
  private final SkillVersionPort versions = mock(SkillVersionPort.class);
  private final SkillSnapshotPort snapshots = mock(SkillSnapshotPort.class);
  private final SkillUsagePort usages = mock(SkillUsagePort.class);
  private final SkillSnapshotAssembler assembler =
      new SkillSnapshotAssembler(versions, snapshots, usages);

  @Test
  void preservesSelectionOrderAndRecordsUsage() {
    UUID versionId = UUID.randomUUID();
    SkillVersion version = version(versionId, SkillState.AVAILABLE);
    when(versions.findVersion(versionId)).thenReturn(Optional.of(version));
    when(snapshots.saveSnapshot(any())).thenAnswer(invocation -> invocation.getArgument(0));

    var result = assembler.assemble(UUID.randomUUID(), UUID.randomUUID(),
        List.of(new SkillSnapshotAssembler.Selection(versionId, "review", "Review")),
        "request-1", "00-trace");

    assertThat(result).singleElement().satisfies(snapshot -> {
      assertThat(snapshot.skillVersionId()).isEqualTo(versionId);
      assertThat(snapshot.executionOrder()).isZero();
      assertThat(snapshot.contentHash()).isEqualTo(version.contentHash());
    });
    verify(usages).recordUsage(any());
  }

  @Test
  void blocksVersionThatWasSuspendedBeforeGateway() {
    UUID versionId = UUID.randomUUID();
    when(versions.findVersion(versionId)).thenReturn(
        Optional.of(version(versionId, SkillState.SUSPENDED)));

    assertThatThrownBy(() -> assembler.assemble(UUID.randomUUID(), UUID.randomUUID(),
        List.of(new SkillSnapshotAssembler.Selection(versionId, "review", "Review")),
        "request-1", "00-trace"))
        .isInstanceOf(SkillManagementService.SkillSemanticValidationException.class);
  }

  private static SkillVersion version(UUID id, SkillState state) {
    return new SkillVersion(id, UUID.randomUUID(), 1, "# Safe", "a".repeat(64), state,
        UUID.randomUUID(), Instant.now(), Instant.now(), null);
  }
}
