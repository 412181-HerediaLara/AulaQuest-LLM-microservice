package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.OpenEvaluatorIncident;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorIncidentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder.EvaluatorUnavailable;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** D-111/D-112: el recorder avisa a una cohorte nueva si se suma a un incidente abierto. */
class EvaluationOutcomeRecorderScopeNotifierTest {

  private static final String MODEL_UNAVAILABLE = "MODEL_UNAVAILABLE";
  private final UUID incidentId = UUID.randomUUID();
  private final ClosedAttempt attempt =
      new ClosedAttempt(
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          new ObjectMapper().createArrayNode());
  private final Instant retryFrom = Instant.parse("2026-10-05T12:30:00Z");
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final DeferredEvaluationPort deferred = mock(DeferredEvaluationPort.class);
  private final EvaluatorIncidentPort incidents = mock(EvaluatorIncidentPort.class);
  private final DeferredEvaluationScopeNotifier scopeNotifier = mock(DeferredEvaluationScopeNotifier.class);
  private final EvaluationOutcomeRecorder recorder =
      new EvaluationOutcomeRecorder(
          events, deferred, incidents, new EvaluationMetrics(null), scopeNotifier);

  @Test
  void notifiesBeforeEnqueuingACohortThatJoinsAnExistingIncident() {
    when(incidents.openIncidentIfNone(MODEL_UNAVAILABLE, null)).thenReturn(Optional.empty());
    when(incidents.findOpenIncident()).thenReturn(Optional.of(openIncident()));

    recorder.recordDeferred(attempt, MODEL_UNAVAILABLE, retryFrom);

    InOrder order = inOrder(scopeNotifier, deferred);
    order.verify(scopeNotifier).notifyCohortJoinedOpenIncident(incidentId, attempt.courseCohortId());
    order.verify(deferred).enqueue(any(DeferredRetryAttempt.class), eq(MODEL_UNAVAILABLE), eq(retryFrom));
  }

  @Test
  void doesNotSendScopeNotificationWhenItOpensANewIncident() {
    when(incidents.openIncidentIfNone(MODEL_UNAVAILABLE, null))
        .thenReturn(Optional.of(openIncident()));
    when(deferred.countOpenByIncident(incidentId)).thenReturn(1);

    recorder.recordDeferred(attempt, MODEL_UNAVAILABLE, retryFrom);

    verify(scopeNotifier, never()).notifyCohortJoinedOpenIncident(any(), any());
    verify(events)
        .enqueue(
            anyString(),
            eq(incidentId.toString()),
            eq(EvaluationOutcomeRecorder.EVALUATOR_UNAVAILABLE),
            any(EvaluatorUnavailable.class));
  }

  @Test
  void doesNotNotifyForNonIncidentDeferrals() {
    recorder.recordDeferred(attempt, "RUBRIC_UNAVAILABLE", retryFrom);

    verify(scopeNotifier, never()).notifyCohortJoinedOpenIncident(any(), any());
    verify(incidents, never()).openIncidentIfNone(anyString(), any());
  }

  private OpenEvaluatorIncident openIncident() {
    return new OpenEvaluatorIncident(incidentId, null, MODEL_UNAVAILABLE, Instant.now());
  }
}
