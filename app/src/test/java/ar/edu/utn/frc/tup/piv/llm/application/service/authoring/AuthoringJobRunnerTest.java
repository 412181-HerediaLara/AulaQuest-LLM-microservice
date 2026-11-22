package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseCohortNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationDependencyUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** El worker cierra, reintenta o deja fallido cada trabajo, sin inventar salida. */
class AuthoringJobRunnerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID ID = UUID.randomUUID();

  private final AuthoringJobStore store = mock(AuthoringJobStore.class);
  private final AuthoringTask task = mock(AuthoringTask.class);
  private final AuthoringJobRunner runner;

  AuthoringJobRunnerTest() {
    when(task.kind()).thenReturn(AuthoringJobKind.PROMPT_DRAFT);
    when(task.domain()).thenReturn(AiCallDomain.GENERATOR);
    runner = new AuthoringJobRunner(store, List.of(task), ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows());
  }

  private void claim(AuthoringJobKind kind, int attempts) {
    var job = new AuthoringJob(ID, new AuthoringJob.Owner(COURSE, TEACHER), kind, AuthoringJobStatus.RUNNING,
        attempts, new AuthoringJob.Payload("{\"in\":1}", null, null));
    when(store.claimNext(AuthoringJobRunner.LEASE, AuthoringJobRunner.MAX_ATTEMPTS))
        .thenReturn(Optional.of(new AuthoringJobStore.Claimed(job, new AuthoringJobStore.Trace("req", "tp"))));
  }

  @Test
  void withNothingQueuedItDoesNothing() {
    when(store.claimNext(any(), anyInt())).thenReturn(Optional.empty());

    assertThat(runner.runNext()).isFalse();
  }

  @Test
  void claimsEnoughTimeForGoldenSetGenerationAndScoring() {
    when(store.claimNext(any(), anyInt())).thenReturn(Optional.empty());

    runner.runNext();

    verify(store).claimNext(AuthoringJobRunner.LEASE, 3);
    // 12 casos x 3 intentos x 3 del Gateway x (120 s + 60 s) = 324 min, más 5 min de margen.
    assertThat(AuthoringJobRunner.LEASE).isEqualTo(Duration.ofMinutes(329));
  }

  @Test
  void aSuccessfulRunClosesTheJobInsideTheCourseAttribution() {
    claim(AuthoringJobKind.PROMPT_DRAFT, 1);
    var seen = new AtomicReference<UUID>();
    when(task.run("{\"in\":1}")).thenAnswer(inv -> {
      seen.set(AiCallScope.current().courseCohortId());
      return "{\"ok\":true}";
    });
    when(store.complete(ID, 1, "{\"ok\":true}")).thenReturn(true);

    assertThat(runner.runNext()).isTrue();

    assertThat(seen.get()).isEqualTo(COURSE);
    verify(store).complete(ID, 1, "{\"ok\":true}");
  }

  @Test
  void aCourseWithoutAiOrBudgetFailsRightAway() {
    claim(AuthoringJobKind.PROMPT_DRAFT, 1);
    when(task.run(anyString())).thenThrow(new CourseAiDisabledException(COURSE, null));
    runner.runNext();
    verify(store).fail(ID, 1, AuthoringJobRunner.AI_DISABLED);

    doThrow(new BudgetExceededException(ModelFunction.GENERATOR, "sin cupo")).when(task).run(anyString());
    runner.runNext();
    verify(store).fail(ID, 1, AuthoringJobRunner.BUDGET_EXHAUSTED);
    verify(store, never()).retryLater(any(), anyInt(), any(), anyString());
  }

  @Test
  void missingCohortFailsWithoutRetry() {
    claim(AuthoringJobKind.PROMPT_DRAFT, 1);
    when(task.run(anyString())).thenThrow(new CourseCohortNotFoundException(COURSE));
    runner.runNext();
    verify(store).fail(ID, 1, AuthoringJobRunner.AUTHORING_FAILED);
    verify(store, never()).retryLater(any(), anyInt(), any(), anyString());
  }

  @Test
  void unavailableCalibrationDependencyIsRetried() {
    claim(AuthoringJobKind.PROMPT_DRAFT, 1);
    when(task.run(anyString())).thenThrow(new CalibrationDependencyUnavailableException(COURSE));
    runner.runNext();
    verify(store).retryLater(ID, 1, Duration.ofSeconds(30), AuthoringJobRunner.AUTHORING_FAILED);
  }

  @Test
  void anInvalidOutputIsRetriedAndThenFails() {
    claim(AuthoringJobKind.PROMPT_DRAFT, 1);
    when(task.run(anyString())).thenThrow(new InvalidAuthoringOutputException("no"));
    runner.runNext();
    verify(store).retryLater(ID, 1, Duration.ofSeconds(30), AuthoringJobRunner.INVALID_MODEL_OUTPUT);

    claim(AuthoringJobKind.PROMPT_DRAFT, AuthoringJobRunner.MAX_ATTEMPTS);
    doThrow(new InvalidModelResponseException("vacía")).when(task).run(anyString());
    runner.runNext();
    verify(store).fail(ID, AuthoringJobRunner.MAX_ATTEMPTS, AuthoringJobRunner.INVALID_MODEL_OUTPUT);
  }

  @Test
  void anUnexpectedFailureIsRetriedWithAGrowingDelay() {
    claim(AuthoringJobKind.PROMPT_DRAFT, 2);
    when(task.run(anyString())).thenThrow(new IllegalStateException("proveedor caído"));
    when(store.retryLater(eq(ID), eq(2), any(), anyString())).thenReturn(false);

    runner.runNext();

    verify(store).retryLater(ID, 2, Duration.ofSeconds(60), AuthoringJobRunner.AUTHORING_FAILED);
  }

  @Test
  void aKindWithoutTaskFails() {
    claim(AuthoringJobKind.GOLDEN_SET_PROPOSAL, 1);

    runner.runNext();

    verify(store).fail(ID, 1, AuthoringJobRunner.AUTHORING_FAILED);
  }

  @Test
  void aJobWithoutTraceStillRuns() {
    var job = new AuthoringJob(ID, new AuthoringJob.Owner(COURSE, null), AuthoringJobKind.PROMPT_DRAFT,
        AuthoringJobStatus.RUNNING, 1, new AuthoringJob.Payload("{}", null, null));
    when(store.claimNext(any(), anyInt())).thenReturn(Optional.of(new AuthoringJobStore.Claimed(job, null)));
    when(task.run("{}")).thenReturn("{}");

    runner.runNext();

    when(store.claimNext(any(), anyInt())).thenReturn(Optional.of(
        new AuthoringJobStore.Claimed(job, new AuthoringJobStore.Trace(null, null))));
    runner.runNext();
    verify(store, org.mockito.Mockito.times(2)).complete(ID, 1, "{}");
  }

  @Test
  void theTaskRunsAsCalibrationAuthoringSoANoAiCourseInCalibrationIsNotBlocked() {
    claim(AuthoringJobKind.PROMPT_DRAFT, 1);
    var marked = new AtomicReference<Boolean>();
    when(task.run("{\"in\":1}")).thenAnswer(inv -> {
      marked.set(AiCallScope.isCalibrationAuthoring());
      return "{}";
    });
    when(store.complete(ID, 1, "{}")).thenReturn(true);

    runner.runNext();

    assertThat(marked.get()).isTrue();
    assertThat(AiCallScope.isCalibrationAuthoring()).isFalse();
  }

  @Test
  void theLeaseGrowsWithTheConfiguration() {
    var proposal = new ar.edu.utn.frc.tup.piv.llm.application.parameter.GoldenSetProposalProperties(5);
    var generator = new ar.edu.utn.frc.tup.piv.llm.application.parameter.GeneratorCallProperties(
        Duration.ofMinutes(10));

    // 12 x 6 x 3 x (10 min + 60 s) = 2376 min, más 5 min de margen.
    assertThat(AuthoringJobRunner.leaseFor(proposal, generator)).isEqualTo(Duration.ofMinutes(2381));
  }

  @Test
  void theConfiguredRunnerClaimsItsDerivedLease() {
    var proposal = new ar.edu.utn.frc.tup.piv.llm.application.parameter.GoldenSetProposalProperties(0);
    var generator = new ar.edu.utn.frc.tup.piv.llm.application.parameter.GeneratorCallProperties(
        Duration.ofSeconds(60));
    when(store.claimNext(any(), anyInt())).thenReturn(Optional.empty());
    var custom = new AuthoringJobRunner(store, List.of(task),
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows(), proposal, generator);

    custom.runNext();

    // 12 x 1 x 3 x 120 s = 72 min, más 5 min de margen.
    verify(store).claimNext(Duration.ofMinutes(77), 3);
  }

  @Test
  void aCopilotTurnIsAttributedToTheCalibrationCopilotAndTheGeneratorTasksKeepTheirs() {
    var copilot = mock(AuthoringTask.class);
    when(copilot.kind()).thenReturn(AuthoringJobKind.COPILOT_TURN);
    when(copilot.domain()).thenReturn(AiCallDomain.CALIBRATION_COPILOT);
    var copilotRunner = new AuthoringJobRunner(store, List.of(copilot), TestOrganization.rows());
    var job = new AuthoringJob(ID, new AuthoringJob.Owner(COURSE, TEACHER), AuthoringJobKind.COPILOT_TURN,
        AuthoringJobStatus.RUNNING, 1, new AuthoringJob.Payload("{\"in\":1}", null, null));
    when(store.claimNext(AuthoringJobRunner.LEASE, AuthoringJobRunner.MAX_ATTEMPTS))
        .thenReturn(Optional.of(new AuthoringJobStore.Claimed(job, new AuthoringJobStore.Trace("req", "tp"))));
    var seen = new AtomicReference<AiCallDomain>();
    when(copilot.run("{\"in\":1}")).thenAnswer(inv -> {
      seen.set(AiCallScope.current().domain());
      return "{\"status\":\"SUCCEEDED\"}";
    });
    when(store.complete(ID, 1, "{\"status\":\"SUCCEEDED\"}")).thenReturn(true);

    copilotRunner.runNext();

    assertThat(seen.get()).isEqualTo(AiCallDomain.CALIBRATION_COPILOT);
    var prompt = new PromptDraftTask(mock(EvaluatorAuthoringModelPort.class), new ObjectMapper());
    assertThat(prompt.domain()).isEqualTo(AiCallDomain.GENERATOR);
  }
}
