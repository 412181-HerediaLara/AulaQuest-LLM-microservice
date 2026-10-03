package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredAttempt;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredEvaluationEntry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.RetrySchedule;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorIncidentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.worker.DeferredEvaluationRetryWorker.EvaluatorRecovered;
import ar.edu.utn.frc.tup.piv.llm.application.worker.DeferredEvaluationRetryWorker.RetryExhausted;
import ar.edu.utn.frc.tup.piv.llm.application.worker.DeferredEvaluationRetryWorker.RetryPolicy;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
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

  private final DeferredEvaluationRepository deferred = mock(DeferredEvaluationRepository.class);
  private final AttemptEvaluationService evaluation = mock(AttemptEvaluationService.class);
  private final EvaluatorIncidentRepository incidents = mock(EvaluatorIncidentRepository.class);
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
  private final RetryPolicy policy =
      new RetryPolicy(10, Duration.ofMinutes(30), Duration.ofMinutes(240));
  private final DeferredEvaluationRetryWorker worker;

  private final UUID incidentId = UUID.randomUUID();
  private final DeferredEvaluationEntry entry =
      new DeferredEvaluationEntry(
          new DeferredAttempt(
              UUID.randomUUID(),
              UUID.randomUUID(),
              UUID.randomUUID(),
              new ObjectMapper().createArrayNode(),
              incidentId),
          1,
          5,
          DeferredEvaluationRepository.RUNNING,
          "MODEL_UNAVAILABLE",
          new RetrySchedule(Instant.now(), Instant.now()));

  DeferredEvaluationRetryWorkerTest() {
    when(transactions.getTransaction(any(TransactionDefinition.class)))
        .thenReturn(new SimpleTransactionStatus());
    worker =
        new DeferredEvaluationRetryWorker(deferred, evaluation, incidents, events, transactions, policy);
    when(deferred.claimDueRetries(10)).thenReturn(List.of(entry));
  }

  @Test
  void aRecoveredRetryResolvesTheIncidentOnceItHasNoOpenAttempts() {
    when(evaluation.evaluate(any())).thenReturn(EvaluationOutcome.COMPLETED);
    when(deferred.countOpenByIncident(incidentId)).thenReturn(0);
    when(incidents.resolveIncident(incidentId)).thenReturn(true);

    worker.retryDue();

    var attempt = ArgumentCaptor.forClass(ClosedAttempt.class);
    verify(evaluation).evaluate(attempt.capture());
    assertThat(attempt.getValue().attemptId()).isEqualTo(entry.attempt().attemptId());
    assertThat(attempt.getValue().transcript()).isEqualTo(entry.attempt().transcript());
    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events)
        .enqueue(
            eq(KafkaTopics.LLM_EVENTS),
            eq(incidentId.toString()),
            eq(DeferredEvaluationRetryWorker.EVALUATOR_RECOVERED),
            payload.capture());
    assertThat(((EvaluatorRecovered) payload.getValue()).incidentId()).isEqualTo(incidentId);
    verify(deferred, never()).recordRetryFailure(any(), any(), any());
  }

  @Test
  void theIncidentStaysOpenWhileOtherAttemptsStillWait() {
    when(evaluation.evaluate(any())).thenReturn(EvaluationOutcome.COMPLETED);
    when(deferred.countOpenByIncident(incidentId)).thenReturn(2);

    worker.retryDue();

    verify(incidents, never()).resolveIncident(any());
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
  }

  @Test
  void onlyWhoeverResolvesTheIncidentAnnouncesTheRecovery() {
    when(evaluation.evaluate(any())).thenReturn(EvaluationOutcome.COMPLETED);
    when(deferred.countOpenByIncident(incidentId)).thenReturn(0);
    when(incidents.resolveIncident(incidentId)).thenReturn(false);

    worker.retryDue();

    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
  }

  @Test
  void aRetryThatIsDeferredAgainKeepsTheReasonAndBacksOff() {
    when(evaluation.evaluate(any())).thenReturn(EvaluationOutcome.DEFERRED);
    Instant before = Instant.now();

    worker.retryDue();

    var nextRetry = ArgumentCaptor.forClass(Instant.class);
    verify(deferred)
        .recordRetryFailure(eq(entry.attempt().attemptId()), isNull(), nextRetry.capture());
    assertThat(nextRetry.getValue()).isAfterOrEqualTo(before.plus(Duration.ofMinutes(60)));
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
  }

  @Test
  void exhaustingTheRetriesAnnouncesTheLongPendingAttempt() {
    when(evaluation.evaluate(any())).thenReturn(EvaluationOutcome.DEFERRED);
    when(deferred.recordRetryFailure(eq(entry.attempt().attemptId()), isNull(), any()))
        .thenReturn(true);

    worker.retryDue();

    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events)
        .enqueue(
            eq(KafkaTopics.LLM_EVENTS),
            eq(entry.attempt().attemptId().toString()),
            eq(DeferredEvaluationRetryWorker.SCORE_DEFERRED_RETRY_EXHAUSTED),
            payload.capture());
    var exhausted = (RetryExhausted) payload.getValue();
    assertThat(exhausted.attemptCount()).isEqualTo(1);
    assertThat(exhausted.courseCohortId()).isEqualTo(entry.attempt().courseCohortId());
  }

  @Test
  void anUnexpectedFailureCountsAsAFailedRetryInsteadOfLeavingTheRowRunning() {
    when(evaluation.evaluate(any())).thenThrow(new IllegalStateException("db down"));

    worker.retryDue();

    verify(deferred)
        .recordRetryFailure(
            eq(entry.attempt().attemptId()), eq(DeferredEvaluationRetryWorker.RETRY_FAILED), any());
  }

  @Test
  void eachRetryRunsWithItsOwnRequestIdAndTraceparent() {
    var requestId = new AtomicReference<String>();
    var traceparent = new AtomicReference<String>();
    when(evaluation.evaluate(any()))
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
    when(deferred.claimDueRetries(10)).thenReturn(List.of());

    worker.retryDue();

    verify(evaluation, never()).evaluate(any());
  }

  @Test
  void theBackoffDoublesAndStopsAtTheCap() {
    assertThat(policy.delayAfter(0)).isEqualTo(Duration.ofMinutes(30));
    assertThat(policy.delayAfter(1)).isEqualTo(Duration.ofMinutes(60));
    assertThat(policy.delayAfter(2)).isEqualTo(Duration.ofMinutes(120));
    assertThat(policy.delayAfter(3)).isEqualTo(Duration.ofMinutes(240));
    assertThat(policy.delayAfter(50)).isEqualTo(Duration.ofMinutes(240));
  }
}
