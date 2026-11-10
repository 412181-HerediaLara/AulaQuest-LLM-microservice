package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationRetryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import ar.edu.utn.frc.tup.piv.llm.application.worker.DeferredEvaluationRetryWorker.RetryPolicy;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

class DeferredEvaluationRetryWorkerTest {

  private final DeferredEvaluationRetryPort deferred = mock(DeferredEvaluationRetryPort.class);
  private final AttemptEvaluationService evaluation = mock(AttemptEvaluationService.class);
  private final EvaluationOutcomeRecorder recorder = mock(EvaluationOutcomeRecorder.class);
  private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
  private final RetryPolicy policy =
      new RetryPolicy(10, Duration.ofMinutes(10));
  private final OrganizationScopeContext scope = new OrganizationScopeContext();
  private final DeferredEvaluationRetryWorker worker;

  private final UUID incidentId = UUID.randomUUID();
  private final UUID challengeId = UUID.randomUUID();
  private final DeferredRetryEntry entry = entryIn("RUNNING", 1);

  DeferredEvaluationRetryWorkerTest() {
    when(transactions.getTransaction(any(TransactionDefinition.class)))
        .thenReturn(new SimpleTransactionStatus());
    when(deferred.countsByState()).thenReturn(java.util.Map.of());
    when(deferred.currentPolicy())
        .thenReturn(new DeferredRetryConfiguration(5, Duration.ofMinutes(30), Duration.ofMinutes(240)));
    worker =
        new DeferredEvaluationRetryWorker(deferred, evaluation, recorder, transactions, policy, scope);
    when(deferred.claimDueRetries(10, policy.lease())).thenReturn(List.of(entry));
    when(deferred.renewLease(any(), any(), any())).thenReturn(true);
    when(deferred.lockLease(any(), any())).thenReturn(true);
    when(deferred.releaseStaleRunning(policy.lease())).thenReturn(List.of());
  }

  private DeferredRetryEntry entryIn(String state, int retryCount) {
    return new DeferredRetryEntry(
        new DeferredRetryAttempt(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            challengeId,
            new ObjectMapper().createArrayNode(),
            incidentId),
        retryCount,
        state,
        UUID.randomUUID(),
        UUID.randomUUID());
  }

  @Test
  void legacyRowsWithoutOrganizationDoNotStopRecoveryOrRetries() {
    var legacy = new DeferredRetryEntry(entry.attempt(), 5, "RETRY_EXHAUSTED", entry.leaseId(), null);
    var recovered = entryIn("RETRY_EXHAUSTED", 5);
    when(deferred.releaseStaleRunning(policy.lease())).thenReturn(List.of(legacy, recovered));
    when(deferred.claimDueRetries(10, policy.lease())).thenReturn(List.of(legacy, entry));
    when(evaluation.retry(any())).thenReturn(EvaluationOutcome.COMPLETED);

    worker.retryDue();

    verify(recorder).recordRetryExhausted(recovered);
    verify(recorder, never()).recordRetryExhausted(legacy);
    verify(evaluation).retry(any());
    assertThat(scope.organizationId()).isEmpty();
  }

  @Test
  void everyRetryRunsWithTheOrganizationOfItsPersistedRow() {
    when(evaluation.retry(any())).thenAnswer(invocation -> {
      assertThat(scope.requireOrganizationId()).isEqualTo(entry.organizationId());
      return EvaluationOutcome.COMPLETED;
    });

    worker.retryDue();

    verify(evaluation).retry(any());
    assertThat(scope.organizationId()).isEmpty();
  }

  @Test
  void aFailureReadingThePolicyOfOneRowDoesNotStopTheRestOfTheBatch() {
    var second = entryIn("RETRY_PENDING", 0);
    when(deferred.claimDueRetries(10, policy.lease())).thenReturn(List.of(entry, second));
    when(deferred.currentPolicy())
        .thenThrow(new IllegalStateException("db caída"))
        .thenReturn(new DeferredRetryConfiguration(5, Duration.ofMinutes(30), Duration.ofMinutes(240)));
    when(evaluation.retry(any())).thenReturn(EvaluationOutcome.COMPLETED);

    worker.retryDue();

    verify(evaluation).retry(any());
    assertThat(scope.organizationId()).isEmpty();
  }

  @Test
  void aRetryThatEvaluatesTheAttemptLeavesTheRowAndTheIncidentToTheRecorder() {
    when(evaluation.retry(any())).thenReturn(EvaluationOutcome.COMPLETED);

    worker.retryDue();

    var attempt = ArgumentCaptor.forClass(ClosedAttempt.class);
    verify(evaluation).retry(attempt.capture());
    assertThat(attempt.getValue().attemptId()).isEqualTo(entry.attempt().attemptId());
    assertThat(attempt.getValue().transcript()).isEqualTo(entry.attempt().transcript());
    verify(deferred, never()).recordRetryFailure(any(), any(), any());
    verify(recorder, never()).recordRetryExhausted(any());
  }

  @Test
  void aRetryCarriesTheStoredChallengeIdToTheEvaluation() {
    when(evaluation.retry(any())).thenReturn(EvaluationOutcome.COMPLETED);

    worker.retryDue();

    var attempt = ArgumentCaptor.forClass(ClosedAttempt.class);
    verify(evaluation).retry(attempt.capture());
    assertThat(attempt.getValue().challengeId()).isEqualTo(challengeId);
  }

  @Test
  void aRetryThatWaitsForItsCalibrationIsNeitherAFailureNorAnAnnouncement() {
    when(evaluation.retry(any())).thenReturn(EvaluationOutcome.CALIBRATION_PENDING);

    worker.retryDue();

    verify(deferred, never()).recordRetryFailure(any(), any(), any());
    verify(recorder, never()).recordRetryExhausted(any());
  }

  @Test
  void aRetrySkippedBecauseTheCourseIsWithoutAiHasNoEffectsInTheWorker() {
    when(evaluation.retry(any())).thenReturn(EvaluationOutcome.SKIPPED_NO_AI);

    worker.retryDue();

    verify(deferred, never()).recordRetryFailure(any(), any(), any());
    verify(recorder, never()).recordRetryExhausted(any());
  }

  @Test
  void aRetryThatWaitsForTheCourseBudgetIsNeitherAFailureNorAnAnnouncement() {
    when(evaluation.retry(any())).thenReturn(EvaluationOutcome.BUDGET_PENDING);

    worker.retryDue();

    verify(deferred, never()).recordRetryFailure(any(), any(), any());
    verify(recorder, never()).recordRetryExhausted(any());
  }

  @Test
  void theAttemptsWaitingForTheBudgetAreResumedBeforeTheDueRetriesAreClaimed() {
    when(evaluation.retry(any())).thenReturn(EvaluationOutcome.COMPLETED);

    worker.retryDue();

    var order = org.mockito.Mockito.inOrder(recorder, deferred);
    order.verify(recorder).resumeBudgetParked(policy.batchSize());
    order.verify(deferred).claimDueRetries(policy.batchSize(), policy.lease());
  }

  @Test
  void theAttemptsOfCoursesThatTurnedAiEnabledAreResumedBeforeTheDueRetriesAreClaimed() {
    when(evaluation.retry(any())).thenReturn(EvaluationOutcome.COMPLETED);

    worker.retryDue();

    var order = org.mockito.Mockito.inOrder(recorder, deferred);
    order.verify(recorder).resumeRulesParked(policy.batchSize());
    order.verify(deferred).claimDueRetries(policy.batchSize(), policy.lease());
  }

  @Test
  void aRetryWhoseChallengeHasNoCalibrationCountsAsAFailedRetryAndKeepsTheRow() {
    when(evaluation.retry(any())).thenThrow(new CalibrationNotAssignedException(challengeId));

    worker.retryDue();

    verify(deferred)
        .recordRetryFailure(
            eq(entry.attempt().attemptId()),
            eq(DeferredEvaluationRetryWorker.CALIBRATION_NOT_ASSIGNED),
            any());
  }

  @Test
  void aRetryThatIsDeferredAgainKeepsTheReasonAndBacksOff() {
    when(evaluation.retry(any())).thenReturn(EvaluationOutcome.DEFERRED);
    Instant before = Instant.now();

    worker.retryDue();

    var nextRetry = ArgumentCaptor.forClass(Instant.class);
    verify(deferred)
        .recordRetryFailure(eq(entry.attempt().attemptId()), isNull(), nextRetry.capture());
    assertThat(nextRetry.getValue()).isAfterOrEqualTo(before.plus(Duration.ofMinutes(60)));
    verify(recorder, never()).recordRetryExhausted(any());
  }

  @Test
  void exhaustingTheRetriesAnnouncesTheLongPendingAttemptAndClosesTheIncident() {
    when(evaluation.retry(any())).thenReturn(EvaluationOutcome.DEFERRED);
    when(deferred.recordRetryFailure(eq(entry.attempt().attemptId()), isNull(), any()))
        .thenReturn(true);

    worker.retryDue();

    verify(recorder).recordRetryExhausted(entry);
  }

  @Test
  void anUnexpectedFailureCountsAsAFailedRetryInsteadOfLeavingTheRowRunning() {
    when(evaluation.retry(any())).thenThrow(new IllegalStateException("db down"));

    worker.retryDue();

    verify(deferred)
        .recordRetryFailure(
            eq(entry.attempt().attemptId()), eq(DeferredEvaluationRetryWorker.RETRY_FAILED), any());
  }

  @Test
  void eachRetryRunsWithItsOwnRequestIdAndTraceparent() {
    var requestId = new AtomicReference<String>();
    var traceparent = new AtomicReference<String>();
    when(evaluation.retry(any()))
        .thenAnswer(
            invocation -> {
              requestId.set(MDC.get(TraceContext.REQUEST_ID_MDC_KEY));
              traceparent.set(MDC.get(TraceContext.TRACEPARENT_MDC_KEY));
              return EvaluationOutcome.DEFERRED;
            });

    worker.retryDue();

    assertThat(TraceContext.isValidRequestId(requestId.get())).isTrue();
    assertThat(TraceContext.isValidTraceparent(traceparent.get())).isTrue();
    assertThat(MDC.get(TraceContext.REQUEST_ID_MDC_KEY)).isNull();
    assertThat(MDC.get(TraceContext.TRACEPARENT_MDC_KEY)).isNull();
  }

  @Test
  void anEmptyQueueDoesNothing() {
    when(deferred.claimDueRetries(10, policy.lease())).thenReturn(List.of());

    worker.retryDue();

    verify(evaluation, never()).retry(any());
  }

  @Test
  void staleRunningRowsAreReleasedBeforeClaimingTheDueOnes() {
    var requeued = entryIn("DEFERRED", 2);
    when(deferred.releaseStaleRunning(policy.lease())).thenReturn(List.of(requeued));
    when(deferred.claimDueRetries(10, policy.lease())).thenReturn(List.of());

    worker.retryDue();

    var order = org.mockito.Mockito.inOrder(deferred);
    order.verify(deferred).releaseStaleRunning(policy.lease());
    order.verify(deferred).claimDueRetries(10, policy.lease());
    verify(recorder, never()).recordRetryExhausted(any());
  }

  @Test
  void aStaleRowWithNoRetriesLeftIsAnnouncedAsExhausted() {
    var spent = entryIn("RETRY_EXHAUSTED", 5);
    when(deferred.releaseStaleRunning(policy.lease())).thenReturn(List.of(spent));
    when(deferred.claimDueRetries(10, policy.lease())).thenReturn(List.of());

    worker.retryDue();

    verify(recorder).recordRetryExhausted(spent);
  }

  @Test
  void theBackoffDoublesAndStopsAtTheCap() {
    DeferredRetryConfiguration persisted =
        new DeferredRetryConfiguration(5, Duration.ofMinutes(30), Duration.ofMinutes(240));
    assertThat(persisted.delayAfter(0)).isEqualTo(Duration.ofMinutes(30));
    assertThat(persisted.delayAfter(1)).isEqualTo(Duration.ofMinutes(60));
    assertThat(persisted.delayAfter(2)).isEqualTo(Duration.ofMinutes(120));
    assertThat(persisted.delayAfter(3)).isEqualTo(Duration.ofMinutes(240));
    assertThat(persisted.delayAfter(50)).isEqualTo(Duration.ofMinutes(240));
  }
}
