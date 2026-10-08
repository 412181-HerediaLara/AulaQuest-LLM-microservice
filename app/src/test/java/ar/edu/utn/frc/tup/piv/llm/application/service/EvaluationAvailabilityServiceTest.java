package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService.CalibrationWorkflowStore;
import ar.edu.utn.frc.tup.piv.llm.application.worker.PendingEvaluationWorker;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EvaluationAvailabilityServiceTest {

  @Test
  void queuesEvaluationWhenNoValidCalibrationExists() {
    var store = mock(CalibrationWorkflowStore.class);
    var service = new EvaluationAvailabilityService(store, true);
    UUID attemptId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    UUID idempotencyKey = UUID.randomUUID();

    when(store.hasValidCalibration(challengeId)).thenReturn(false);
    when(store.enqueue(attemptId, challengeId, idempotencyKey)).thenReturn(true);

    boolean queued = service.queueWhenUnavailable(attemptId, challengeId, idempotencyKey);

    assertThat(queued).isTrue();
    verify(store).enqueue(attemptId, challengeId, idempotencyKey);
  }

  @Test
  void aChallengeWithoutAssignedCalibrationFailsInsteadOfPretendingToQueue() {
    var store = mock(CalibrationWorkflowStore.class);
    var service = new EvaluationAvailabilityService(store, true);
    UUID attemptId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    UUID idempotencyKey = UUID.randomUUID();
    when(store.hasValidCalibration(challengeId)).thenReturn(false);
    when(store.enqueue(attemptId, challengeId, idempotencyKey)).thenReturn(false);

    assertThatThrownBy(() -> service.queueWhenUnavailable(attemptId, challengeId, idempotencyKey))
        .isInstanceOf(CalibrationNotAssignedException.class)
        .hasMessageContaining(challengeId.toString());
  }

  @Test
  void doesNotQueueEvaluationWhenValidCalibrationExists() {
    var store = mock(CalibrationWorkflowStore.class);
    var service = new EvaluationAvailabilityService(store, true);
    UUID attemptId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    UUID idempotencyKey = UUID.randomUUID();

    when(store.hasValidCalibration(challengeId)).thenReturn(true);

    boolean queued = service.queueWhenUnavailable(attemptId, challengeId, idempotencyKey);

    assertThat(queued).isFalse();
    verify(store, never()).enqueue(attemptId, challengeId, idempotencyKey);
  }

  @Test
  void whenGateIsDisabledQueueWhenUnavailableReturnsFalseWithoutCalibrationCheck() {
    var store = mock(CalibrationWorkflowStore.class);
    var service = new EvaluationAvailabilityService(store, false);
    UUID attemptId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    UUID idempotencyKey = UUID.randomUUID();

    boolean queued = service.queueWhenUnavailable(attemptId, challengeId, idempotencyKey);

    assertThat(queued).isFalse();
    verify(store, never()).hasValidCalibration(any());
    verify(store, never()).enqueue(any(), any(), any());
  }

  @Test
  void whenChallengeIdIsNullQueueWhenUnavailableReturnsFalseWithoutCalibrationCheck() {
    var store = mock(CalibrationWorkflowStore.class);
    var service = new EvaluationAvailabilityService(store, true);
    UUID attemptId = UUID.randomUUID();
    UUID idempotencyKey = UUID.randomUUID();

    boolean queued = service.queueWhenUnavailable(attemptId, null, idempotencyKey);

    assertThat(queued).isFalse();
    verify(store, never()).hasValidCalibration(any());
    verify(store, never()).enqueue(any(), any(), any());
  }

  @Test
  void pendingEvaluationWorkerResumesAllEligibleQueuedEvaluations() {
    var workflow = mock(CalibrationWorkflowService.class);
    var worker = new PendingEvaluationWorker(workflow);

    when(workflow.resumeNext()).thenReturn(true).thenReturn(true).thenReturn(false);

    worker.resume();

    verify(workflow, org.mockito.Mockito.times(3)).resumeNext();
  }
}
