package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService.CalibrationWorkflowStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService.QueuedEvaluation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationStateMachine.CalibrationState;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;

class CalibrationWorkflowServiceCharacterizationTest {
  @Test
  void queueSkipsPersistenceWhenChallengeHasValidCalibration() {
    RecordingStore store = new RecordingStore();
    CalibrationWorkflowService service = new CalibrationWorkflowService(store);
    UUID attemptId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    UUID idempotencyKey = UUID.randomUUID();
    store.validCalibration = true;

    service.queue(attemptId, challengeId, idempotencyKey);

    assertThat(store.checkedChallengeIds).containsExactly(challengeId);
    assertThat(store.enqueuedAttempts).isEmpty();
  }

  @Test
  void resumeNextClaimsAndStartsItemWithItsSnapshottedRunIdUnaffected() {
    RecordingStore store = new RecordingStore();
    CalibrationWorkflowService service = new CalibrationWorkflowService(store);
    UUID pendingId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    UUID calibrationRunId = UUID.randomUUID();
    QueuedEvaluation queued = new QueuedEvaluation(pendingId, challengeId, calibrationRunId);
    store.nextQueued = Optional.of(queued);
    store.validCalibration = true;
    store.markRunningResult = true;

    assertThat(service.resumeNext()).isTrue();

    assertThat(store.claimCalls).isEqualTo(1);
    assertThat(store.checkedChallengeIds).containsExactly(challengeId);
    assertThat(store.markedRunningIds).containsExactly(pendingId);
    assertThat(queued.calibrationRunId()).isEqualTo(calibrationRunId);
  }

  private static final class RecordingStore implements CalibrationWorkflowStore {
    private boolean validCalibration;
    private boolean markRunningResult;
    private int claimCalls;
    private Optional<QueuedEvaluation> nextQueued = Optional.empty();
    private final List<UUID> checkedChallengeIds = new ArrayList<>();
    private final List<UUID> enqueuedAttempts = new ArrayList<>();
    private final List<UUID> markedRunningIds = new ArrayList<>();

    @Override
    public boolean transition(UUID runId, CalibrationState from, CalibrationState to) {
      return false;
    }

    @Override
    public boolean isPassed(UUID runId) {
      return false;
    }

    @Override
    public boolean isPassed(UUID courseId, UUID runId) {
      return false;
    }

    @Override
    public void activate(UUID courseId, UUID runId, CallerIdentity actor) { }

    @Override
    public boolean hasValidCalibration(UUID challengeId) {
      checkedChallengeIds.add(challengeId);
      return validCalibration;
    }

    @Override
    public boolean enqueue(UUID attemptId, UUID challengeId, UUID key) {
      enqueuedAttempts.add(attemptId);
      return true;
    }

    @Override
    public Optional<QueuedEvaluation> claimNextQueued() {
      claimCalls++;
      return nextQueued;
    }

    @Override
    public boolean markRunning(UUID pendingId) {
      markedRunningIds.add(pendingId);
      return markRunningResult;
    }
  }
}
