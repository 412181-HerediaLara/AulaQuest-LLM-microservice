package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunView;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationReproducibilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunManagementPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetReferencePort;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationRunServiceSkillSnapshotTest {
  @Test
  void enqueueFreezesVersionedSkillsAndBindsCompiledProfileToRun() {
    CalibrationRunManagementPort runs = mock(CalibrationRunManagementPort.class);
    CalibrationReproducibilityPort artifacts = mock(CalibrationReproducibilityPort.class);
    AuditRecordPort audit = mock(AuditRecordPort.class);
    GoldenSetReferencePort goldenSets = mock(GoldenSetReferencePort.class);
    EffectiveRubricConfigurationPort rubrics = mock(EffectiveRubricConfigurationPort.class);
    CalibrationSkillProfileSnapshotService snapshots =
        mock(CalibrationSkillProfileSnapshotService.class);
    UUID courseId = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    UUID deploymentId = UUID.randomUUID();
    UUID idempotencyKey = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID profileId = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("gateway", UUID.randomUUID(), "request", "trace");
    CalibrationRunView run = new CalibrationRunView(
        new CalibrationRunView.Identity(runId, courseId, "COURSE"),
        new CalibrationRunView.Progress("QUEUED", 0),
        new CalibrationRunView.Targets(rubricId, goldenId, deploymentId),
        new CalibrationRunView.Metrics(null, null),
        new CalibrationRunView.Audit("MANUAL", Instant.now(), null, null, null, null));
    when(goldenSets.countCases(goldenId)).thenReturn(3);
    when(goldenSets.hasCompleteReferenceScores(eq(goldenId), anyList())).thenReturn(true);
    when(rubrics.effectiveDimensions(rubricId)).thenReturn(List.of());
    when(runs.createCourseRun(eq(courseId), any(), eq(idempotencyKey), eq(actor.delegatedUserId()), anyLong()))
        .thenReturn(run);
    when(snapshots.capture(any())).thenReturn(profileId);

    CalibrationRunService service = new CalibrationRunService(runs, artifacts, audit,
        new ObjectMapper(), goldenSets, rubrics, snapshots);
    var result = service.enqueue(new CalibrationRunService.EnqueueRequest(courseId, rubricId,
        goldenId, deploymentId, idempotencyKey, actor));

    assertThat(result.id()).isEqualTo(runId);
    verify(snapshots).capture(any(CalibrationSkillProfileSnapshotService.CaptureCommand.class));
    verify(runs).bindEffectiveProfile(runId, profileId);
  }

  @Test
  void replayingAKeyWithAnotherModelLeavesTheExistingRunUntouched() {
    CalibrationRunManagementPort runs = mock(CalibrationRunManagementPort.class);
    AuditRecordPort audit = mock(AuditRecordPort.class);
    CalibrationReproducibilityPort artifacts = mock(CalibrationReproducibilityPort.class);
    CalibrationSkillProfileSnapshotService snapshots = mock(CalibrationSkillProfileSnapshotService.class);
    GoldenSetReferencePort goldenSets = mock(GoldenSetReferencePort.class);
    EffectiveRubricConfigurationPort rubrics = mock(EffectiveRubricConfigurationPort.class);
    UUID courseId = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    UUID modelA = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("gateway", UUID.randomUUID(), "request", "trace");
    CalibrationRunView existing = new CalibrationRunView(
        new CalibrationRunView.Identity(UUID.randomUUID(), courseId, "COURSE"),
        new CalibrationRunView.Progress("PASSED", 0),
        new CalibrationRunView.Targets(rubricId, goldenId, modelA),
        new CalibrationRunView.Metrics(null, null),
        new CalibrationRunView.Audit("MANUAL", Instant.now(), null, null, null, null));
    when(goldenSets.countCases(goldenId)).thenReturn(3);
    when(goldenSets.hasCompleteReferenceScores(eq(goldenId), anyList())).thenReturn(true);
    when(rubrics.effectiveDimensions(rubricId)).thenReturn(List.of());
    when(runs.createCourseRun(eq(courseId), any(), eq(key), eq(actor.delegatedUserId()), anyLong()))
        .thenReturn(existing);
    CalibrationRunService service = new CalibrationRunService(runs, artifacts, audit,
        new ObjectMapper(), goldenSets, rubrics, snapshots);

    var result = service.enqueue(new CalibrationRunService.EnqueueRequest(courseId, rubricId,
        goldenId, UUID.randomUUID(), key, actor));

    assertThat(result).isSameAs(existing);
    verify(snapshots, never()).capture(any());
    verify(runs, never()).bindEffectiveProfile(any(), any());
    verify(audit, never()).record(any(), any(), any(), any(), any());
  }
}
