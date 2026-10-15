package ar.edu.utn.frc.tup.piv.llm.application.skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.CompileEffectiveProfileUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CompiledEffectiveEvaluationProfile;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;

class CalibrationSkillProfileSnapshotServiceTest {
  @Test
  void freezesSelectedVersionAndCompilesItIntoEffectiveProfile() {
    SkillVersionPort versions = mock(SkillVersionPort.class);
    SkillSnapshotAssembler assembler = mock(SkillSnapshotAssembler.class);
    CompileEffectiveProfileUseCase compiler = mock(CompileEffectiveProfileUseCase.class);
    UUID runId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    UUID deploymentId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    UUID artifactId = UUID.randomUUID();
    UUID profileId = UUID.randomUUID();
    SkillSnapshot snapshot = new SkillSnapshot(UUID.randomUUID(), runId, versionId, "review", 2,
        "Review", "# immutable instruction", "a".repeat(64), 0, Instant.now());
    when(versions.findVersionWithMetadata(versionId)).thenReturn(Optional.of(
        new SkillVersionPort.SkillVersionWithMetadata(null, "Review", "", "PRIVATE", UUID.randomUUID())));
    when(versions.findArtifactByVersion(versionId)).thenReturn(Optional.of(
        new SkillArtifact(artifactId, "review", "MARKDOWN", Instant.now())));
    when(assembler.assemble(any(), any(), any(), any(), any())).thenReturn(List.of(snapshot));
    when(compiler.compile(any())).thenReturn(new CompileEffectiveProfileUseCase.CompiledProfileResult(
        new CompiledEffectiveEvaluationProfile(courseId, "1/1/1/1", "b".repeat(64), "{}"), profileId));

    var service = new CalibrationSkillProfileSnapshotService(versions, assembler, compiler,
        new ObjectMapper());
    UUID result = service.capture(new CalibrationSkillProfileSnapshotService.CaptureCommand(
        runId, courseId, null, deploymentId, UUID.randomUUID(), UUID.randomUUID(),
        List.of(versionId), "request-1", null));

    assertThat(result).isEqualTo(profileId);
    verify(assembler).assemble(eq(runId), eq(courseId), any(), eq("request-1"), any());
    var command = org.mockito.ArgumentCaptor.forClass(
        CompileEffectiveProfileUseCase.CompileEffectiveProfileCommand.class);
    verify(compiler).compile(command.capture());
    assertThat(command.getValue().canonicalProfileJson()).contains(versionId.toString(),
        "# immutable instruction", "review");
  }
}
