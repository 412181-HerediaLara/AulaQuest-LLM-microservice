package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringInput;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Encolar el pedido del docente: curso con IA, idempotencia y traza. */
class EvaluatorAuthoringServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", TEACHER, "req-1", "00-trace-01");

  private final AuthoringJobStore store = mock(AuthoringJobStore.class);
  private final EvaluatorAuthoringService service =
      new EvaluatorAuthoringService(store, new ObjectMapper(),
          new CourseAiGuard(id -> CourseAiMode.AI_ENABLED, id -> CalibrationPermission.ALLOWED));

  private static AuthoringJob queued(UUID id) {
    return new AuthoringJob(id, new AuthoringJob.Owner(COURSE, TEACHER), AuthoringJobKind.PROMPT_DRAFT,
        AuthoringJobStatus.QUEUED, 0, new AuthoringJob.Payload("{}", null, null));
  }

  private EvaluatorAuthoringService.Submission submission(UUID key) {
    return new EvaluatorAuthoringService.Submission(COURSE, AuthoringJobKind.PROMPT_DRAFT, AuthoringFixtures.input(), key);
  }

  @Test
  void enqueuesWithTheOwnerTheHashAndTheTrace() {
    UUID id = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    when(store.enqueue(any())).thenReturn(new AuthoringJobStore.Enqueued(id, true));
    when(store.find(COURSE, AuthoringJobKind.PROMPT_DRAFT, id)).thenReturn(Optional.of(queued(id)));

    var job = service.submit(submission(key), ACTOR);

    var captor = ArgumentCaptor.forClass(AuthoringJobStore.NewJob.class);
    verify(store).enqueue(captor.capture());
    var sent = captor.getValue();
    assertThat(job.id()).isEqualTo(id);
    assertThat(sent.owner()).isEqualTo(new AuthoringJob.Owner(COURSE, TEACHER));
    assertThat(sent.idempotencyKey()).isEqualTo(key);
    assertThat(sent.requestHash()).isEqualTo(EvaluatorAuthoringService.sha256(sent.input())).hasSize(64);
    assertThat(sent.input()).contains("autonomia");
    assertThat(sent.trace()).isEqualTo(new AuthoringJobStore.Trace("req-1", "00-trace-01"));
  }

  @Test
  void withoutAKeyEveryRequestIsNew() {
    UUID id = UUID.randomUUID();
    when(store.enqueue(any())).thenReturn(new AuthoringJobStore.Enqueued(id, true));
    when(store.find(COURSE, AuthoringJobKind.PROMPT_DRAFT, id)).thenReturn(Optional.of(queued(id)));

    service.submit(submission(null), ACTOR);

    var captor = ArgumentCaptor.forClass(AuthoringJobStore.NewJob.class);
    verify(store).enqueue(captor.capture());
    assertThat(captor.getValue().idempotencyKey()).isNotNull();
  }

  @Test
  void theSameKeyWithAnotherRequestIsRejected() {
    when(store.enqueue(any())).thenReturn(new AuthoringJobStore.Enqueued(UUID.randomUUID(), false));

    assertThatThrownBy(() -> service.submit(submission(UUID.randomUUID()), ACTOR))
        .isInstanceOf(IdempotencyKeyReusedException.class);
  }

  @Test
  void aKeyOwnedByAnotherTeacherIsRejected() {
    UUID id = UUID.randomUUID();
    when(store.enqueue(any())).thenReturn(new AuthoringJobStore.Enqueued(id, true));
    when(store.find(COURSE, AuthoringJobKind.PROMPT_DRAFT, id)).thenReturn(Optional.of(
        new AuthoringJob(id, new AuthoringJob.Owner(COURSE, UUID.randomUUID()), AuthoringJobKind.PROMPT_DRAFT,
            AuthoringJobStatus.QUEUED, 0, new AuthoringJob.Payload("{}", null, null))));
    assertThatThrownBy(() -> service.submit(submission(UUID.randomUUID()), ACTOR))
        .isInstanceOf(IdempotencyKeyReusedException.class);
  }

  @Test
  void aJobThatVanishedRightAfterEnqueueingIsAnInternalError() {
    when(store.enqueue(any())).thenReturn(new AuthoringJobStore.Enqueued(UUID.randomUUID(), true));
    when(store.find(any(), any(), any())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.submit(submission(null), ACTOR)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aCourseWithoutAiIsRejectedBeforeEnqueueing() {
    var noAi = new EvaluatorAuthoringService(store, new ObjectMapper(), new CourseAiGuard(id -> CourseAiMode.NO_AI));

    assertThatThrownBy(() -> noAi.submit(submission(null), ACTOR)).isInstanceOf(CourseAiDisabledException.class);
    verify(store, never()).enqueue(any());
  }

  @Test
  void enqueuesWhenCohortIsInCalibrationEvenIfAiDisabled() {
    var inCalibration = new EvaluatorAuthoringService(store, new ObjectMapper(),
        new CourseAiGuard(id -> CourseAiMode.NO_AI, id -> CalibrationPermission.ALLOWED));
    UUID id = UUID.randomUUID();
    when(store.enqueue(any())).thenReturn(new AuthoringJobStore.Enqueued(id, true));
    when(store.find(COURSE, AuthoringJobKind.PROMPT_DRAFT, id)).thenReturn(Optional.of(queued(id)));

    var job = inCalibration.submit(submission(null), ACTOR);

    assertThat(job.id()).isEqualTo(id);
    verify(store).enqueue(any());
  }

  @Test
  void aCourseWithoutCalibrationPermissionIsRejectedBeforeEnqueueing() {
    var denied = new EvaluatorAuthoringService(store, new ObjectMapper(),
        new CourseAiGuard(id -> CourseAiMode.AI_ENABLED, id -> CalibrationPermission.DENIED));

    assertThatThrownBy(() -> denied.submit(submission(null), ACTOR)).isInstanceOf(CourseAiDisabledException.class);
    verify(store, never()).enqueue(any());
  }

  @Test
  void findsOnlyWithinTheCourseAndKind() {
    UUID id = UUID.randomUUID();
    when(store.find(COURSE, AuthoringJobKind.PROMPT_DRAFT, id)).thenReturn(Optional.of(queued(id)));

    assertThat(service.find(COURSE, AuthoringJobKind.PROMPT_DRAFT, id)).isPresent();
    assertThat(service.find(UUID.randomUUID(), AuthoringJobKind.PROMPT_DRAFT, id)).isEmpty();
  }

  @Test
  void anUnserializableInputIsAClientError() {
    assertThatThrownBy(() -> service.submit(new EvaluatorAuthoringService.Submission(COURSE,
        AuthoringJobKind.PROMPT_DRAFT, new Object(), null), ACTOR)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theChosenModelChangesTheRequestHashSoAKeyCannotBeReusedWithAnotherOne() {
    UUID id = UUID.randomUUID();
    when(store.enqueue(any())).thenReturn(new AuthoringJobStore.Enqueued(id, true));
    when(store.find(COURSE, AuthoringJobKind.RUBRIC_PREFLIGHT, id)).thenReturn(Optional.of(queued(id)));
    UUID key = UUID.randomUUID();
    var plain = new RubricAuthoringInput("Evaluá", BundleFixtures.drafts(), 3);
    var chosen = new RubricAuthoringInput("Evaluá", BundleFixtures.drafts(), 3, UUID.randomUUID());

    service.submit(new EvaluatorAuthoringService.Submission(COURSE, AuthoringJobKind.RUBRIC_PREFLIGHT, plain, key),
        ACTOR);
    service.submit(new EvaluatorAuthoringService.Submission(COURSE, AuthoringJobKind.RUBRIC_PREFLIGHT, chosen, key),
        ACTOR);

    var captor = ArgumentCaptor.forClass(AuthoringJobStore.NewJob.class);
    verify(store, org.mockito.Mockito.times(2)).enqueue(captor.capture());
    assertThat(captor.getAllValues().get(0).input()).doesNotContain("deploymentId");
    assertThat(captor.getAllValues().get(1).input()).contains("deploymentId");
    assertThat(captor.getAllValues().get(0).requestHash()).isNotEqualTo(captor.getAllValues().get(1).requestHash());
  }

  @Test
  void aCopilotTurnIsEnqueuedUnderItsOwnDomainAndTheCalibrationPermission() {
    var inCalibration = new EvaluatorAuthoringService(store, new ObjectMapper(),
        new CourseAiGuard(id -> CourseAiMode.NO_AI, id -> CalibrationPermission.ALLOWED));
    UUID id = UUID.randomUUID();
    when(store.enqueue(any())).thenReturn(new AuthoringJobStore.Enqueued(id, true));
    when(store.find(COURSE, AuthoringJobKind.COPILOT_TURN, id)).thenReturn(Optional.of(new AuthoringJob(id,
        new AuthoringJob.Owner(COURSE, TEACHER), AuthoringJobKind.COPILOT_TURN, AuthoringJobStatus.QUEUED, 0,
        new AuthoringJob.Payload("{}", null, null))));

    var job = inCalibration.submit(new EvaluatorAuthoringService.Submission(COURSE, AuthoringJobKind.COPILOT_TURN,
        AuthoringFixtures.input(), null, AiCallDomain.CALIBRATION_COPILOT), ACTOR);

    assertThat(job.kind()).isEqualTo(AuthoringJobKind.COPILOT_TURN);
    verify(store).enqueue(any());
  }

  @Test
  void aCopilotTurnWithoutCalibrationPermissionIsRejectedBeforeEnqueueing() {
    var denied = new EvaluatorAuthoringService(store, new ObjectMapper(),
        new CourseAiGuard(id -> CourseAiMode.AI_ENABLED, id -> CalibrationPermission.DENIED));

    assertThatThrownBy(() -> denied.submit(new EvaluatorAuthoringService.Submission(COURSE,
        AuthoringJobKind.COPILOT_TURN, AuthoringFixtures.input(), null, AiCallDomain.CALIBRATION_COPILOT), ACTOR))
        .isInstanceOf(CourseAiDisabledException.class);
    verify(store, never()).enqueue(any());
  }
}
