package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredAttempt;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorIncidentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorIncidentRepository.EvaluatorIncident;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreCalculated;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreDeferred;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Efectos de salida de una evaluación: publica `SCORE_CALCULATED` o
 * `SCORE_DEFERRED` y mantiene la cola diferida y los incidentes de evaluador
 * caído (US #369). Debe llamarse dentro de la transacción de quien evalúa. */
@Service
public class EvaluationOutcomeRecorder {
  /** Tipo de evento publicado al abrirse un incidente de evaluador caído. */
  public static final String EVALUATOR_UNAVAILABLE = "EVALUATOR_UNAVAILABLE";

  /** Outbox transaccional de eventos. */
  private final KafkaEventProducer events;
  /** Cola de intentos diferidos. */
  private final DeferredEvaluationRepository deferred;
  /** Incidentes de evaluador caído. */
  private final EvaluatorIncidentRepository incidents;

  /** @param eventsParam outbox transaccional de eventos
   * @param deferredParam cola de intentos diferidos
   * @param incidentsParam incidentes de evaluador caído */
  public EvaluationOutcomeRecorder(
      KafkaEventProducer eventsParam,
      DeferredEvaluationRepository deferredParam,
      EvaluatorIncidentRepository incidentsParam) {
    this.events = eventsParam;
    this.deferred = deferredParam;
    this.incidents = incidentsParam;
  }

  /** Publica el puntaje y cierra la fila diferida del intento, si la había.
   * @param score evento con el puntaje calculado */
  public void recordScored(ScoreCalculated score) {
    events.enqueue(
        KafkaTopics.LLM_EVENTS,
        score.attemptId().toString(),
        AttemptEvaluationService.SCORE_CALCULATED,
        score);
    deferred.markCompleted(score.attemptId());
  }

  /** Cierra la fila diferida de un intento que ya tenía su evaluación.
   * @param attemptId intento ya evaluado */
  public void recordAlreadyScored(UUID attemptId) {
    deferred.markCompleted(attemptId);
  }

  /** Publica `SCORE_DEFERRED`, deja el intento en la cola diferida y, si el
   * evaluador se cayó, abre un único incidente y lo anuncia.
   * @param attempt intento que no se pudo evaluar
   * @param reason motivo ciego del diferimiento
   * @param retryFrom momento desde el cual se puede reintentar */
  public void recordDeferred(ClosedAttempt attempt, String reason, Instant retryFrom) {
    events.enqueue(
        KafkaTopics.LLM_EVENTS,
        attempt.attemptId().toString(),
        AttemptEvaluationService.SCORE_DEFERRED,
        new ScoreDeferred(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            reason,
            retryFrom.toString()));
    Optional<EvaluatorIncident> opened = Optional.empty();
    UUID incidentId = null;
    if (AttemptEvaluationService.MODEL_UNAVAILABLE.equals(reason)) {
      opened = incidents.openIncidentIfNone(reason, null);
      incidentId = opened.or(incidents::findOpenIncident).map(EvaluatorIncident::id).orElse(null);
    }
    deferred.enqueue(
        new DeferredAttempt(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            attempt.transcript(),
            incidentId),
        reason,
        retryFrom);
    // Después del enqueue, para que el alcance informado ya incluya este intento.
    opened.ifPresent(incident -> publishUnavailable(incident, attempt.courseCohortId()));
  }

  private void publishUnavailable(EvaluatorIncident incident, UUID courseCohortId) {
    events.enqueue(
        KafkaTopics.LLM_EVENTS,
        incident.id().toString(),
        EVALUATOR_UNAVAILABLE,
        new EvaluatorUnavailable(
            incident.id(),
            incident.deploymentId(),
            incident.reasonCode(),
            incident.openedAt().toString(),
            courseCohortId,
            deferred.countOpenByIncident(incident.id())));
  }

  /** @param incidentId incidente de evaluador caído
   * @param deploymentId despliegue afectado, si se conoce
   * @param reasonCode código ciego del motivo
   * @param occurredAt momento de apertura del incidente
   * @param courseCohortId cohorte del intento que abrió el incidente
   * @param affectedAttemptCount diferidas abiertas del incidente */
  public record EvaluatorUnavailable(
      UUID incidentId,
      UUID deploymentId,
      String reasonCode,
      String occurredAt,
      UUID courseCohortId,
      int affectedAttemptCount) { }
}
