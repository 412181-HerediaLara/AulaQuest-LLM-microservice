package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.OpenEvaluatorIncident;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorIncidentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationReviewFlagPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAvailabilityService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreCalculated;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder.EvaluatorRecovered;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder.EvaluatorUnavailable;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder.RetryExhausted;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class EvaluationOutcomeRecorderTest {

  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final DeferredEvaluationPort deferred = mock(DeferredEvaluationPort.class);
  private final EvaluatorIncidentPort incidents = mock(EvaluatorIncidentPort.class);
  private final EvaluationReviewFlagPort reviewFlags = mock(EvaluationReviewFlagPort.class);
  private final EvaluationAvailabilityService availability =
      mock(EvaluationAvailabilityService.class);
  private final EvaluationOutcomeRecorder recorder =
      new EvaluationOutcomeRecorder(
          events, deferred, incidents, new EvaluationMetrics(null), reviewFlags, availability);

  private final ClosedAttempt attempt =
      new ClosedAttempt(
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          new ObjectMapper().createArrayNode().add("hola"));
  private final Instant retryFrom = Instant.parse("2026-10-03T12:30:00Z");

  @Test
  void aModelThatIsDownOpensAnIncidentAndAnnouncesItKeyedByTheIncident() {
    var incident = new OpenEvaluatorIncident(UUID.randomUUID(), null, "MODEL_UNAVAILABLE", Instant.now());
    when(incidents.openIncidentIfNone("MODEL_UNAVAILABLE", null)).thenReturn(Optional.of(incident));
    when(deferred.countOpenByIncident(incident.id())).thenReturn(1);

    recorder.recordDeferred(attempt, "MODEL_UNAVAILABLE", retryFrom);

    var queued = ArgumentCaptor.forClass(DeferredRetryAttempt.class);
    verify(deferred).enqueue(queued.capture(), eq("MODEL_UNAVAILABLE"), eq(retryFrom));
    assertThat(queued.getValue().incidentId()).isEqualTo(incident.id());
    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events)
        .enqueue(
            eq(KafkaTopics.LLM_EVENTS),
            eq(incident.id().toString()),
            eq(EvaluationOutcomeRecorder.EVALUATOR_UNAVAILABLE),
            payload.capture());
    var unavailable = (EvaluatorUnavailable) payload.getValue();
    assertThat(unavailable.courseCohortId()).isEqualTo(attempt.courseCohortId());
    assertThat(unavailable.affectedAttemptCount()).isEqualTo(1);
    verify(events)
        .enqueueForCourse(eq(KafkaTopics.LLM_EVENTS), eq(attempt.attemptId().toString()), eq("SCORE_DEFERRED"), any(), any());
  }

  @Test
  void aSecondFailureJoinsTheOpenIncidentWithoutAnnouncingItAgain() {
    var open = new OpenEvaluatorIncident(UUID.randomUUID(), null, "MODEL_UNAVAILABLE", Instant.now());
    when(incidents.openIncidentIfNone("MODEL_UNAVAILABLE", null)).thenReturn(Optional.empty());
    when(incidents.findOpenIncident()).thenReturn(Optional.of(open));

    recorder.recordDeferred(attempt, "MODEL_UNAVAILABLE", retryFrom);

    var queued = ArgumentCaptor.forClass(DeferredRetryAttempt.class);
    verify(deferred).enqueue(queued.capture(), eq("MODEL_UNAVAILABLE"), eq(retryFrom));
    assertThat(queued.getValue().incidentId()).isEqualTo(open.id());
    verify(events, never())
        .enqueue(any(), anyString(), eq(EvaluationOutcomeRecorder.EVALUATOR_UNAVAILABLE), any());
  }

  @Test
  void anAlreadyScoredAttemptOnlyClosesItsDeferredRow() {
    recorder.recordAlreadyScored(attempt.attemptId());

    verify(deferred).markCompleted(attempt.attemptId());
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void anAttemptAlreadyClosedWithoutScoreClosesItsRowAndNeverAnnouncesARecovery() {
    var incidentId = UUID.randomUUID();
    when(deferred.markCompleted(attempt.attemptId())).thenReturn(Optional.of(incidentId));
    when(deferred.countOpenByIncident(incidentId)).thenReturn(0);
    when(incidents.resolveIncident(incidentId)).thenReturn(true);

    recorder.recordAlreadyNotEvaluated(attempt.attemptId());

    verify(deferred).markCompleted(attempt.attemptId());
    verify(incidents).resolveIncident(incidentId);
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void theLastOpenAttemptOfAnIncidentResolvesItAndAnnouncesTheRecovery() {
    var incidentId = UUID.randomUUID();
    when(deferred.markCompleted(attempt.attemptId())).thenReturn(Optional.of(incidentId));
    when(deferred.countOpenByIncident(incidentId)).thenReturn(0);
    when(incidents.resolveIncident(incidentId)).thenReturn(true);

    recorder.recordAlreadyScored(attempt.attemptId());

    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events)
        .enqueue(
            eq(KafkaTopics.LLM_EVENTS),
            eq(incidentId.toString()),
            eq(EvaluationOutcomeRecorder.EVALUATOR_RECOVERED),
            payload.capture());
    assertThat(((EvaluatorRecovered) payload.getValue()).incidentId()).isEqualTo(incidentId);
  }

  @Test
  void anAttemptEvaluatedByTheNormalPathAlsoResolvesTheIncident() {
    var incidentId = UUID.randomUUID();
    when(deferred.markCompleted(attempt.attemptId())).thenReturn(Optional.of(incidentId));
    when(deferred.countOpenByIncident(incidentId)).thenReturn(0);
    when(incidents.resolveIncident(incidentId)).thenReturn(true);

    recorder.recordScored(scoreOf(attempt), Instant.now());

    verify(incidents).resolveIncident(incidentId);
    verify(events)
        .enqueue(any(), eq(incidentId.toString()), eq(EvaluationOutcomeRecorder.EVALUATOR_RECOVERED), any());
  }

  @Test
  void theIncidentStaysOpenWhileOtherAttemptsStillWait() {
    var incidentId = UUID.randomUUID();
    when(deferred.markCompleted(attempt.attemptId())).thenReturn(Optional.of(incidentId));
    when(deferred.countOpenByIncident(incidentId)).thenReturn(2);

    recorder.recordAlreadyScored(attempt.attemptId());

    verify(incidents, never()).resolveIncident(any());
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void onlyWhoeverResolvesTheIncidentAnnouncesTheRecovery() {
    var incidentId = UUID.randomUUID();
    when(deferred.markCompleted(attempt.attemptId())).thenReturn(Optional.of(incidentId));
    when(deferred.countOpenByIncident(incidentId)).thenReturn(0);
    when(incidents.resolveIncident(incidentId)).thenReturn(false);

    recorder.recordAlreadyScored(attempt.attemptId());

    verify(events, never()).enqueue(any(), anyString(), anyString(), any());

    verify(events, never()).enqueueForCourse(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void whenTheLastOpenAttemptExhaustsItsRetriesTheIncidentClosesWithoutARecoveryEvent() {
    var incidentId = UUID.randomUUID();
    var exhausted = exhaustedEntry(incidentId);
    when(deferred.countOpenByIncident(incidentId)).thenReturn(0);
    when(incidents.resolveIncident(incidentId)).thenReturn(true);

    recorder.recordRetryExhausted(exhausted);

    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events)
        .enqueueForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(attempt.attemptId().toString()),
            eq(EvaluationOutcomeRecorder.SCORE_DEFERRED_RETRY_EXHAUSTED),
            payload.capture(), any());
    var announced = (RetryExhausted) payload.getValue();
    assertThat(announced.attemptCount()).isEqualTo(5);
    assertThat(announced.courseCohortId()).isEqualTo(attempt.courseCohortId());
    verify(incidents).resolveIncident(incidentId);
    verify(events, never())
        .enqueue(any(), anyString(), eq(EvaluationOutcomeRecorder.EVALUATOR_RECOVERED), any());
  }

  @Test
  void anExhaustedAttemptDoesNotCloseAnIncidentThatStillHasOpenAttempts() {
    var incidentId = UUID.randomUUID();
    when(deferred.countOpenByIncident(incidentId)).thenReturn(1);

    recorder.recordRetryExhausted(exhaustedEntry(incidentId));

    verify(incidents, never()).resolveIncident(any());
  }

  @Test
  void anExhaustedAttemptWithoutIncidentOnlyAnnouncesItself() {
    recorder.recordRetryExhausted(exhaustedEntry(null));

    verify(incidents, never()).resolveIncident(any());
    verify(deferred, never()).countOpenByIncident(any());
  }

  @Test
  void anUnexpectedFailureQueuesTheAttemptWithItsTranscriptAndPublishesNothing() {
    recorder.recordUnexpectedFailure(attempt, retryFrom);

    var queued = ArgumentCaptor.forClass(DeferredRetryAttempt.class);
    verify(deferred)
        .enqueue(queued.capture(), eq(EvaluationOutcomeRecorder.UNEXPECTED_ERROR), eq(retryFrom));
    assertThat(queued.getValue().attemptId()).isEqualTo(attempt.attemptId());
    assertThat(queued.getValue().courseCohortId()).isEqualTo(attempt.courseCohortId());
    assertThat(queued.getValue().learnerId()).isEqualTo(attempt.learnerId());
    assertThat(queued.getValue().transcript()).isEqualTo(attempt.transcript());
    assertThat(queued.getValue().challengeId()).isEqualTo(attempt.challengeId());
    assertThat(queued.getValue().incidentId()).isNull();
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), anyString(), any(), any());
    verify(incidents, never()).openIncidentIfNone(any(), any());
  }

  @Test
  void aDeferredAttemptIsQueuedWithItsChallengeSoTheRetryCanRevalidateTheCalibration() {
    recorder.recordDeferred(attempt, "INVALID_MODEL_RESPONSE", retryFrom);

    var queued = ArgumentCaptor.forClass(DeferredRetryAttempt.class);
    verify(deferred).enqueue(queued.capture(), eq("INVALID_MODEL_RESPONSE"), eq(retryFrom));
    assertThat(queued.getValue().challengeId()).isEqualTo(attempt.challengeId());
  }

  @Test
  void anAttemptWhoseCalibrationIsNoLongerValidWaitsForItWithoutAnotherScoreDeferred() {
    var incidentId = UUID.randomUUID();
    when(availability.queueWhenUnavailable(
            attempt.attemptId(), attempt.challengeId(), attempt.attemptId()))
        .thenReturn(true);
    when(deferred.markCompleted(attempt.attemptId())).thenReturn(Optional.of(incidentId));
    when(deferred.countOpenByIncident(incidentId)).thenReturn(0);
    when(incidents.resolveIncident(incidentId)).thenReturn(true);

    assertThat(recorder.deferToCalibration(attempt)).isTrue();

    verify(deferred).markCompleted(attempt.attemptId());
    // El evaluador no respondió: se cierra el incidente, pero no se anuncia una recuperación.
    verify(incidents).resolveIncident(incidentId);
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void anAttemptWithAValidCalibrationIsLeftToTheEvaluation() {
    when(availability.queueWhenUnavailable(
            attempt.attemptId(), attempt.challengeId(), attempt.attemptId()))
        .thenReturn(false);

    assertThat(recorder.deferToCalibration(attempt)).isFalse();

    verify(deferred, never()).markCompleted(any());
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void aChallengeWithoutAssignedCalibrationFailsTheCheckAndKeepsTheDeferredRow() {
    when(availability.queueWhenUnavailable(any(), any(), any()))
        .thenThrow(new CalibrationNotAssignedException(attempt.challengeId()));

    assertThatThrownBy(() -> recorder.deferToCalibration(attempt))
        .isInstanceOf(CalibrationNotAssignedException.class);

    verify(deferred, never()).markCompleted(any());
  }

  private static ScoreCalculated scoreOf(ClosedAttempt closed) {
    var score = mock(ScoreCalculated.class);
    when(score.attemptId()).thenReturn(closed.attemptId());
    return score;
  }

  private DeferredRetryEntry exhaustedEntry(UUID incidentId) {
    return new DeferredRetryEntry(
        new DeferredRetryAttempt(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            attempt.challengeId(),
            null,
            incidentId),
        5,
        DeferredEvaluationRepository.RETRY_EXHAUSTED,
        null,
        UUID.randomUUID());
  }

  // --- Compuerta de calibración (decisión 8) ---

  private final ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationGate gate =
      mock(ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationGate.class);

  private EvaluationOutcomeRecorder gated() {
    recorder.setCalibrationGate(gate);
    return recorder;
  }

  private java.util.function.Consumer<Runnable> inline() {
    return Runnable::run;
  }

  @Test
  void anAttemptOfAnUncalibratedCourseParksWithItsTranscriptInsteadOfBeingEvaluated() {
    when(gate.holds(attempt.challengeId(), attempt.courseCohortId())).thenReturn(true);
    when(deferred.deferredSince(attempt.attemptId())).thenReturn(Optional.empty());

    var outcome = gated().unlessCourseWaits(
        attempt, ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationEngine.MODEL,
        () -> { throw new AssertionError("no debe evaluar"); }, inline());

    assertThat(outcome).isEqualTo(
        ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome
            .CALIBRATION_PENDING);
    var parked = ArgumentCaptor.forClass(DeferredRetryAttempt.class);
    verify(deferred).park(parked.capture(), eq(EvaluationOutcomeRecorder.CALIBRATION_GATE_WAIT));
    assertThat(parked.getValue().transcript()).isEqualTo(attempt.transcript());
  }

  @Test
  void anAttemptThatWaitedPastTheLimitIsEvaluatedAnyway() {
    when(gate.holds(attempt.challengeId(), attempt.courseCohortId())).thenReturn(true);
    var since = Instant.now().minusSeconds(80_000);
    when(deferred.deferredSince(attempt.attemptId())).thenReturn(Optional.of(since));
    when(gate.expired(eq(since), org.mockito.ArgumentMatchers.any())).thenReturn(true);

    var outcome = gated().unlessCourseWaits(
        attempt, ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationEngine.MODEL,
        () -> ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome
            .COMPLETED, inline());

    assertThat(outcome).isEqualTo(
        ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome.COMPLETED);
    verify(deferred, org.mockito.Mockito.never()).park(org.mockito.ArgumentMatchers.any(), eq(
        EvaluationOutcomeRecorder.CALIBRATION_GATE_WAIT));
  }

  @Test
  void aCalibratedCourseIsEvaluatedWithoutWaiting() {
    when(gate.holds(attempt.challengeId(), attempt.courseCohortId())).thenReturn(false);

    var outcome = gated().unlessCourseWaits(
        attempt, ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationEngine.MODEL,
        () -> ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome
            .COMPLETED, inline());

    assertThat(outcome).isEqualTo(
        ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome.COMPLETED);
  }

  @Test
  void onlyAnUncalibratedEvaluationUnderTheGateIsMarked() {
    assertThat(recorder.evaluatedUncalibrated(false)).as("sin compuerta").isFalse();
    recorder.setCalibrationGate(gate);
    when(gate.enabled()).thenReturn(true);
    assertThat(recorder.evaluatedUncalibrated(false)).isTrue();
    assertThat(recorder.evaluatedUncalibrated(true)).isFalse();
    when(gate.enabled()).thenReturn(false);
    assertThat(recorder.evaluatedUncalibrated(false)).as("compuerta apagada").isFalse();
  }

  @Test
  void theSweepWakesWhatIsCalibratedOrExpiredAndKeepsWhatStillWaits() {
    var organization = UUID.randomUUID();
    var now = Instant.now();
    var calibrated = new ar.edu.utn.frc.tup.piv.llm.application.model.ParkedAttempt(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), organization, now);
    var expired = new ar.edu.utn.frc.tup.piv.llm.application.model.ParkedAttempt(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), organization, now.minusSeconds(80_000));
    var waiting = new ar.edu.utn.frc.tup.piv.llm.application.model.ParkedAttempt(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), organization, now);
    var orphan = new ar.edu.utn.frc.tup.piv.llm.application.model.ParkedAttempt(
        UUID.randomUUID(), UUID.randomUUID(), null, null, now);
    when(deferred.parkedAttemptsAfter(EvaluationOutcomeRecorder.CALIBRATION_GATE_WAIT, null, 10))
        .thenReturn(java.util.List.of(calibrated, expired, waiting, orphan));
    when(gate.holds(calibrated.challengeId(), calibrated.courseCohortId())).thenReturn(false);
    when(gate.holds(expired.challengeId(), expired.courseCohortId())).thenReturn(true);
    when(gate.holds(waiting.challengeId(), waiting.courseCohortId())).thenReturn(true);
    when(gate.expired(eq(expired.since()), org.mockito.ArgumentMatchers.any())).thenReturn(true);
    when(deferred.wakeParkedAttempt(org.mockito.ArgumentMatchers.any(), eq(
        EvaluationOutcomeRecorder.CALIBRATION_GATE_WAIT))).thenReturn(true);
    var bound = new java.util.ArrayList<UUID>();

    int resumed = gated().resumeCalibrationParked(10, (org, work) -> {
      bound.add(org);
      work.run();
    });

    assertThat(resumed).isEqualTo(2);
    assertThat(bound).containsOnly(organization);
    verify(deferred).wakeParkedAttempt(calibrated.attemptId(), EvaluationOutcomeRecorder.CALIBRATION_GATE_WAIT);
    verify(deferred).wakeParkedAttempt(expired.attemptId(), EvaluationOutcomeRecorder.CALIBRATION_GATE_WAIT);
    verify(deferred, org.mockito.Mockito.never()).wakeParkedAttempt(
        waiting.attemptId(), EvaluationOutcomeRecorder.CALIBRATION_GATE_WAIT);
  }

  @Test
  void theSweepDoesNothingWithoutTheGate() {
    assertThat(recorder.resumeCalibrationParked(10, (org, work) -> work.run())).isZero();
  }
}
