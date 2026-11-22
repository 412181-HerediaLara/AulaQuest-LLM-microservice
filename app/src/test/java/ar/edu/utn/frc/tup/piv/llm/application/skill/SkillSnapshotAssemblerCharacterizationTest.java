package ar.edu.utn.frc.tup.piv.llm.application.skill;

import static org.assertj.core.api.Assertions.assertThat;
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
import java.util.ArrayList;

class SkillSnapshotAssemblerCharacterizationTest {
  @Test
  void snapshotsSelectionsInInputOrderWithHistoricalLabelsAndUsageContext() {
    RecordingVersions versions = new RecordingVersions();
    RecordingSnapshots snapshots = new RecordingSnapshots();
    RecordingUsages usages = new RecordingUsages();
    SkillSnapshotAssembler assembler = new SkillSnapshotAssembler(versions, snapshots, usages);
    UUID runId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    UUID firstVersionId = UUID.randomUUID();
    UUID secondVersionId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    SkillVersion firstVersion = version(firstVersionId, 2, "first-content", "a".repeat(64));
    SkillVersion secondVersion = version(secondVersionId, 7, "second-content", "b".repeat(64));
    versions.values.put(firstVersionId, firstVersion);
    versions.values.put(secondVersionId, secondVersion);
    List<SkillSnapshotAssembler.Selection> selections = List.of(
        new SkillSnapshotAssembler.Selection(firstVersionId, "first-key", "Old first name"),
        new SkillSnapshotAssembler.Selection(secondVersionId, "second-key", "Old second name", challengeId));

    var result = assembler.assemble(runId, courseId, selections, "request-8", "trace-8");

    assertThat(result).hasSize(2);
    assertThat(result).extracting(snapshot -> snapshot.executionOrder()).containsExactly(0, 1);
    assertThat(result).extracting(snapshot -> snapshot.skillVersionId())
        .containsExactly(firstVersionId, secondVersionId);
    assertThat(result).extracting(snapshot -> snapshot.displayName())
        .containsExactly("Old first name", "Old second name");
    assertThat(result).extracting(snapshot -> snapshot.contentMarkdown())
        .containsExactly("first-content", "second-content");
    assertThat(result).allSatisfy(snapshot -> assertThat(snapshot.calibrationRunId()).isEqualTo(runId));
    assertThat(usages.recorded).hasSize(2);
    assertThat(usages.recorded).anySatisfy(usage -> {
      assertThat(usage.courseId()).isEqualTo(courseId);
      assertThat(usage.calibrationRunId()).isEqualTo(runId);
      assertThat(usage.requestId()).isEqualTo("request-8");
      assertThat(usage.traceparent()).isEqualTo("trace-8");
      assertThat(usage.usageKind()).isEqualTo("CALIBRATION");
    });
    assertThat(usages.recorded).anySatisfy(usage -> {
      assertThat(usage.skillVersionId()).isEqualTo(secondVersionId);
      assertThat(usage.challengeId()).isEqualTo(challengeId);
    });
  }

  private static SkillVersion version(UUID id, int number, String content, String hash) {
    Instant now = Instant.parse("2026-10-08T12:00:00Z");
    return new SkillVersion(id, UUID.randomUUID(), number, content, hash, SkillState.AVAILABLE,
        UUID.randomUUID(), now, now, null);
  }

  private static final class RecordingVersions implements SkillVersionPort {
    private final java.util.Map<UUID, SkillVersion> values = new java.util.HashMap<>();

    @Override
    public boolean keyInUse(String skillKey) {
      return false;
    }

    @Override
    public Optional<SkillVersion> findVersion(UUID skillVersionId) {
      return Optional.ofNullable(values.get(skillVersionId));
    }

    @Override
    public Optional<ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact> findArtifact(
        String skillKey) {
      return Optional.empty();
    }

    @Override
    public Optional<SkillVersion> findVersion(String skillKey, int versionNumber) {
      return Optional.empty();
    }

    @Override
    public List<SkillVersion> findVersions(String skillKey) {
      return List.of();
    }

    @Override
    public ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact saveArtifact(
        ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact artifact) {
      return artifact;
    }

    @Override
    public SkillVersion saveVersion(SkillVersion version) {
      return version;
    }

    @Override
    public boolean hasCalibratedAttachment(UUID artifactId) {
      return false;
    }
  }

  private static final class RecordingSnapshots implements SkillSnapshotPort {
    private final List<ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillSnapshot> recorded =
        new ArrayList<>();

    @Override
    public ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillSnapshot saveSnapshot(
        ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillSnapshot snapshot) {
      recorded.add(snapshot);
      return snapshot;
    }

    @Override
    public List<ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillSnapshot> findSnapshots(UUID runId) {
      return recorded.stream().filter(snapshot -> snapshot.calibrationRunId().equals(runId)).toList();
    }
  }

  private static final class RecordingUsages implements SkillUsagePort {
    private final List<Usage> recorded = new ArrayList<>();

    @Override
    public void recordUsage(Usage usage) {
      recorded.add(usage);
    }
  }
}
