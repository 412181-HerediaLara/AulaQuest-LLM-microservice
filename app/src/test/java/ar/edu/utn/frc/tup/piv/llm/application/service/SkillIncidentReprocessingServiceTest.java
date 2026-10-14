package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SkillIncidentReprocessingException;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.ReprocessSkillIncidentUseCase.ReprocessSkillIncidentCommand;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.ReprocessSkillIncidentUseCase.ReprocessingResult;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.AttemptSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.IncidentSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.PendingReprocessingRun;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.ReprocessingRun;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.SkillVersionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.ReprocessingStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class SkillIncidentReprocessingServiceTest {

  private SkillIncidentReprocessingPort port;
  private SkillIncidentReprocessingService service;

  @BeforeEach
  void setUp() {
    port = mock(SkillIncidentReprocessingPort.class);
    service = new SkillIncidentReprocessingService(port, new ObjectMapper());
  }

  @Test
  void reprocessCreatesNewRunReenqueuesAndCompletes() {
    UUID incident = UUID.randomUUID();
    UUID origin = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    UUID snapshotId = UUID.randomUUID();
    givenNewRun(incident, origin, attempt, runId, course, snapshotId);
    when(port.reenqueueAttempt(any(), any(), any(), any(), any(), any())).thenReturn(true);

    ReprocessingResult result = service.reprocess(command(incident, origin, null, attempt));

    assertThat(result.created()).isTrue();
    assertThat(result.status()).isEqualTo(ReprocessingStatus.COMPLETED);
    assertThat(result.reprocessingRunId()).isEqualTo(runId);
    verify(port).markRunning(runId);
    verify(port).markCompleted(runId);
    verify(port, never()).markFailed(any(), anyString());
  }

  @Test
  void exhaustedAttemptWaitsForOriginTranscriptInsteadOfReenqueueing() {
    UUID incident = UUID.randomUUID();
    UUID origin = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    when(port.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
    when(port.findIncident(incident))
        .thenReturn(Optional.of(new IncidentSnapshot("RESOLVED", "SKILL_INCIDENT")));
    when(port.findSkillVersion(origin))
        .thenReturn(Optional.of(new SkillVersionSnapshot("AVAILABLE")));
    when(port.findAttempt(attempt))
        .thenReturn(Optional.of(new AttemptSnapshot(course, null, null, "hash", "RETRY_EXHAUSTED")));
    when(port.insertPending(any()))
        .thenReturn(Optional.of(new ReprocessingRun(runId, "PENDING")));

    ReprocessingResult result = service.reprocess(command(incident, origin, null, attempt));

    assertThat(result.status()).isEqualTo(ReprocessingStatus.AWAITING_ORIGIN_RESEND);
    verify(port).markRunning(runId);
    verify(port).markAwaitingOriginResend(runId);
    verify(port, never()).reenqueueAttempt(any(), any(), any(), any(), any(), any());
    verify(port, never()).markCompleted(runId);
  }

  @Test
  void reprocessStoresMinimalSafeSnapshotWhenNoProfileLinked() {
    UUID incident = UUID.randomUUID();
    UUID origin = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    when(port.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
    when(port.findIncident(incident))
        .thenReturn(Optional.of(new IncidentSnapshot("RESOLVED", "SKILL_INCIDENT")));
    when(port.findSkillVersion(origin))
        .thenReturn(Optional.of(new SkillVersionSnapshot("AVAILABLE")));
    when(port.findAttempt(attempt))
        .thenReturn(Optional.of(new AttemptSnapshot(course, null, null, "hash-xyz", "DEFERRED")));
    when(port.insertPending(any()))
        .thenReturn(Optional.of(new ReprocessingRun(runId, "PENDING")));
    when(port.reenqueueAttempt(any(), any(), any(), any(), any(), any())).thenReturn(true);

    service.reprocess(command(incident, origin, null, attempt));

    ArgumentCaptor<PendingReprocessingRun> captor =
        ArgumentCaptor.forClass(PendingReprocessingRun.class);
    verify(port).insertPending(captor.capture());
    assertThat(captor.getValue().snapshotContent())
        .contains("transcriptHash", "hash-xyz")
        .contains(course.toString())
        .doesNotContain("mensaje");
  }

  @Test
  void reprocessIsNoOpOnReplayWithTheSameKey() {
    UUID runId = UUID.randomUUID();
    when(port.findByIdempotencyKey("fixed-key"))
        .thenReturn(Optional.of(new ReprocessingRun(runId, "COMPLETED")));

    ReprocessingResult result =
        service.reprocess(
            new ReprocessSkillIncidentCommand(
                UUID.randomUUID(), UUID.randomUUID(), null, UUID.randomUUID(),
                "Motivo", "fixed-key", "req-1", "trace-1"));

    assertThat(result.created()).isFalse();
    assertThat(result.status()).isEqualTo(ReprocessingStatus.COMPLETED);
    assertThat(result.idempotencyKey()).isEqualTo("fixed-key");
    verify(port, never()).insertPending(any());
    verify(port, never()).reenqueueAttempt(any(), any(), any(), any(), any(), any());
  }

  @Test
  void reprocessRetriesAnExistingFailedRun() {
    UUID incident = UUID.randomUUID();
    UUID origin = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    when(port.findByIdempotencyKey("fixed-key"))
        .thenReturn(Optional.of(new ReprocessingRun(runId, "FAILED")));
    when(port.retryFailed("fixed-key"))
        .thenReturn(Optional.of(new ReprocessingRun(runId, "PENDING")));
    when(port.findAttempt(attempt))
        .thenReturn(Optional.of(new AttemptSnapshot(UUID.randomUUID(), null, null, "h", "DEFERRED")));
    when(port.reenqueueAttempt(any(), any(), any(), any(), any(), any())).thenReturn(true);

    ReprocessingResult result = service.reprocess(
        new ReprocessSkillIncidentCommand(
            incident, origin, null, attempt, "Motivo", "fixed-key", "req-1", "trace-1"));

    assertThat(result.created()).isTrue();
    assertThat(result.reprocessingRunId()).isEqualTo(runId);
    assertThat(result.status()).isEqualTo(ReprocessingStatus.COMPLETED);
    verify(port).markRunning(runId);
    verify(port).reenqueueAttempt(
        eq(attempt), eq(incident), eq("Motivo"), eq("fixed-key"), eq("req-1"), eq("trace-1"));
  }

  @Test
  void concurrentRetryOfFailedRunReturnsTheWinnerWithoutReenqueueingAgain() {
    UUID runId = UUID.randomUUID();
    when(port.findByIdempotencyKey("fixed-key"))
        .thenReturn(Optional.of(new ReprocessingRun(runId, "FAILED")))
        .thenReturn(Optional.of(new ReprocessingRun(runId, "RUNNING")));
    when(port.retryFailed("fixed-key")).thenReturn(Optional.empty());

    ReprocessingResult result = service.reprocess(
        new ReprocessSkillIncidentCommand(
            UUID.randomUUID(), UUID.randomUUID(), null, UUID.randomUUID(),
            "Motivo", "fixed-key", "req-1", "trace-1"));

    assertThat(result.created()).isFalse();
    assertThat(result.status()).isEqualTo(ReprocessingStatus.RUNNING);
    verify(port, never()).reenqueueAttempt(any(), any(), any(), any(), any(), any());
  }

  @Test
  void reprocessRejectsWhenTheIncidentAlreadyHasAnOpenRun() {
    UUID incident = UUID.randomUUID();
    when(port.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
    when(port.hasOpenRun(incident)).thenReturn(true);

    assertThatThrownBy(
            () -> service.reprocess(command(incident, UUID.randomUUID(), null, UUID.randomUUID())))
        .isInstanceOfSatisfying(
            SkillIncidentReprocessingException.class,
            exception -> assertThat(exception.code())
                .isEqualTo(SkillIncidentReprocessingService.REPROCESSING_ALREADY_OPEN));

    verify(port).lockIncident(incident);
    verify(port, never()).findIncident(any());
    verify(port, never()).insertPending(any());
  }

  @Test
  void reprocessRejectsUnresolvedIncident() {
    UUID incident = UUID.randomUUID();
    when(port.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
    when(port.findIncident(incident))
        .thenReturn(Optional.of(new IncidentSnapshot("OPEN", "SKILL_INCIDENT")));

    assertThatThrownBy(() -> service.reprocess(command(incident, UUID.randomUUID(), null, UUID.randomUUID())))
        .isInstanceOf(SkillIncidentReprocessingException.class)
        .extracting(exception -> ((SkillIncidentReprocessingException) exception).code())
        .isEqualTo(SkillIncidentReprocessingService.INCIDENT_NOT_REPROCESSABLE);
    verify(port, never()).insertPending(any());
  }

  @Test
  void reprocessRejectsMissingIncident() {
    when(port.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
    when(port.findIncident(any())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.reprocess(command(UUID.randomUUID(), UUID.randomUUID(), null, UUID.randomUUID())))
        .isInstanceOf(SkillIncidentReprocessingException.class)
        .extracting(exception -> ((SkillIncidentReprocessingException) exception).code())
        .isEqualTo(SkillIncidentReprocessingService.INCIDENT_NOT_FOUND);
  }

  @Test
  void reprocessRejectsMissingOriginSkillVersion() {
    UUID incident = UUID.randomUUID();
    when(port.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
    when(port.findIncident(incident))
        .thenReturn(Optional.of(new IncidentSnapshot("RESOLVED", "SKILL_INCIDENT")));
    when(port.findSkillVersion(any())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.reprocess(command(incident, UUID.randomUUID(), null, UUID.randomUUID())))
        .isInstanceOf(SkillIncidentReprocessingException.class)
        .extracting(exception -> ((SkillIncidentReprocessingException) exception).code())
        .isEqualTo(SkillIncidentReprocessingService.SKILL_VERSION_NOT_FOUND);
  }

  @Test
  void reprocessRejectsDisabledTargetVersionWithoutPersisting() {
    UUID incident = UUID.randomUUID();
    UUID origin = UUID.randomUUID();
    UUID disabled = UUID.randomUUID();
    when(port.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
    when(port.findIncident(incident))
        .thenReturn(Optional.of(new IncidentSnapshot("RESOLVED", "SKILL_INCIDENT")));
    when(port.findSkillVersion(origin))
        .thenReturn(Optional.of(new SkillVersionSnapshot("AVAILABLE")));
    when(port.findSkillVersion(disabled))
        .thenReturn(Optional.of(new SkillVersionSnapshot("DISABLED")));

    assertThatThrownBy(() -> service.reprocess(command(incident, origin, disabled, UUID.randomUUID())))
        .isInstanceOf(SkillIncidentReprocessingException.class)
        .extracting(exception -> ((SkillIncidentReprocessingException) exception).code())
        .isEqualTo(SkillIncidentReprocessingService.SKILL_VERSION_NOT_INVOCABLE);
    verify(port, never()).insertPending(any());
  }

  @Test
  void reprocessRejectsMissingAttempt() {
    UUID incident = UUID.randomUUID();
    UUID origin = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    when(port.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
    when(port.findIncident(incident))
        .thenReturn(Optional.of(new IncidentSnapshot("RESOLVED", "SKILL_INCIDENT")));
    when(port.findSkillVersion(origin))
        .thenReturn(Optional.of(new SkillVersionSnapshot("AVAILABLE")));
    when(port.findAttempt(attempt)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.reprocess(command(incident, origin, null, attempt)))
        .isInstanceOf(SkillIncidentReprocessingException.class)
        .extracting(exception -> ((SkillIncidentReprocessingException) exception).code())
        .isEqualTo(SkillIncidentReprocessingService.ATTEMPT_NOT_FOUND);
  }

  @Test
  void reprocessFailsClosedWhenReenqueueDoesNotApply() {
    UUID incident = UUID.randomUUID();
    UUID origin = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    givenNewRun(incident, origin, attempt, runId, UUID.randomUUID(), null);
    when(port.reenqueueAttempt(any(), any(), any(), any(), any(), any())).thenReturn(false);

    assertThatThrownBy(() -> service.reprocess(command(incident, origin, null, attempt)))
        .isInstanceOf(SkillIncidentReprocessingException.class)
        .extracting(exception -> ((SkillIncidentReprocessingException) exception).code())
        .isEqualTo(SkillIncidentReprocessingService.REPROCESSING_FAILED);
    verify(port).markFailed(runId, SkillIncidentReprocessingService.REPROCESSING_FAILED);
    verify(port, never()).markCompleted(runId);
  }

  @Test
  void reprocessHandlesInsertRaceWithNoOpReplay() {
    UUID incident = UUID.randomUUID();
    UUID origin = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    when(port.findByIdempotencyKey(anyString()))
        .thenReturn(Optional.empty())
        .thenReturn(Optional.of(new ReprocessingRun(runId, "PENDING")));
    when(port.findIncident(incident))
        .thenReturn(Optional.of(new IncidentSnapshot("RESOLVED", "SKILL_INCIDENT")));
    when(port.findSkillVersion(origin))
        .thenReturn(Optional.of(new SkillVersionSnapshot("AVAILABLE")));
    when(port.findAttempt(attempt))
        .thenReturn(Optional.of(new AttemptSnapshot(UUID.randomUUID(), null, null, "h", "DEFERRED")));
    when(port.insertPending(any())).thenReturn(Optional.empty());

    ReprocessingResult result = service.reprocess(command(incident, origin, null, attempt));

    assertThat(result.created()).isFalse();
    assertThat(result.reprocessingRunId()).isEqualTo(runId);
    verify(port, never()).reenqueueAttempt(any(), any(), any(), any(), any(), any());
  }

  @Test
  void reprocessRejectsIncompleteCommand() {
    assertThatThrownBy(() -> service.reprocess(
            new ReprocessSkillIncidentCommand(null, null, null, null, null, null, null, null)))
        .isInstanceOf(SkillIncidentReprocessingException.class)
        .extracting(exception -> ((SkillIncidentReprocessingException) exception).code())
        .isEqualTo(SkillIncidentReprocessingService.REPROCESS_REQUEST_INVALID);
  }

  @Test
  void deterministicKeyIsStableAndDistinctPerLogicalTriple() {
    UUID incident = UUID.randomUUID();
    UUID origin = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();

    String first = SkillIncidentReprocessingService.deterministicKey(command(incident, origin, null, attempt));
    String replay = SkillIncidentReprocessingService.deterministicKey(command(incident, origin, null, attempt));
    String other = SkillIncidentReprocessingService.deterministicKey(
        command(incident, origin, null, UUID.randomUUID()));

    assertThat(first).isEqualTo(replay).isNotEqualTo(other);
  }

  private void givenNewRun(
      UUID incident, UUID origin, UUID attempt, UUID runId, UUID course, UUID snapshotId) {
    when(port.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
    when(port.findIncident(incident))
        .thenReturn(Optional.of(new IncidentSnapshot("RESOLVED", "SKILL_INCIDENT")));
    when(port.findSkillVersion(origin))
        .thenReturn(Optional.of(new SkillVersionSnapshot("AVAILABLE")));
    when(port.findAttempt(attempt))
        .thenReturn(Optional.of(new AttemptSnapshot(course, snapshotId, "{\"profile\":1}", "h", "DEFERRED")));
    when(port.insertPending(any()))
        .thenReturn(Optional.of(new ReprocessingRun(runId, "PENDING")));
  }

  private ReprocessSkillIncidentCommand command(
      UUID incident, UUID origin, UUID target, UUID attempt) {
    return new ReprocessSkillIncidentCommand(
        incident, origin, target, attempt, "Motivo", null, "req-1", "trace-1");
  }
}
