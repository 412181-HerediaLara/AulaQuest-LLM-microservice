package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredAttempt;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorIncidentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorIncidentRepository.EvaluatorIncident;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder.EvaluatorUnavailable;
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
  private final DeferredEvaluationRepository deferred = mock(DeferredEvaluationRepository.class);
  private final EvaluatorIncidentRepository incidents = mock(EvaluatorIncidentRepository.class);
  private final EvaluationOutcomeRecorder recorder =
      new EvaluationOutcomeRecorder(events, deferred, incidents);

  private final ClosedAttempt attempt =
      new ClosedAttempt(
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          new ObjectMapper().createArrayNode().add("hola"));
  private final Instant retryFrom = Instant.parse("2026-10-03T12:30:00Z");

  @Test
  void aModelThatIsDownOpensAnIncidentAndAnnouncesItKeyedByTheIncident() {
    var incident = new EvaluatorIncident(UUID.randomUUID(), "OPEN", "MODEL_UNAVAILABLE", null, Instant.now());
    when(incidents.openIncidentIfNone("MODEL_UNAVAILABLE", null)).thenReturn(Optional.of(incident));
    when(deferred.countOpenByIncident(incident.id())).thenReturn(1);

    recorder.recordDeferred(attempt, "MODEL_UNAVAILABLE", retryFrom);

    var queued = ArgumentCaptor.forClass(DeferredAttempt.class);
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
        .enqueue(eq(KafkaTopics.LLM_EVENTS), eq(attempt.attemptId().toString()), eq("SCORE_DEFERRED"), any());
  }

  @Test
  void aSecondFailureJoinsTheOpenIncidentWithoutAnnouncingItAgain() {
    var open = new EvaluatorIncident(UUID.randomUUID(), "OPEN", "MODEL_UNAVAILABLE", null, Instant.now());
    when(incidents.openIncidentIfNone("MODEL_UNAVAILABLE", null)).thenReturn(Optional.empty());
    when(incidents.findOpenIncident()).thenReturn(Optional.of(open));

    recorder.recordDeferred(attempt, "MODEL_UNAVAILABLE", retryFrom);

    var queued = ArgumentCaptor.forClass(DeferredAttempt.class);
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
  }
}
