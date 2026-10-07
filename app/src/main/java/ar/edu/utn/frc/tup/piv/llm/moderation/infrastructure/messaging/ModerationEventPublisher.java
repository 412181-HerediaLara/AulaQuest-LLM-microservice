package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.messaging;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.LogSafe;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionExpiredEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionResolvedEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationResolutionDomainEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Adaptador de infraestructura para publicar eventos de dominio de moderación
 * (LLM-S12-H02 / T4, LLM-EP01-H07). Publica eventos internos vía {@link
 * ApplicationEventPublisher} de Spring (para listeners locales, p. ej.
 * auditoría/métricas), notifica al alumno de forma real a través de {@link
 * ModerationNotificationClient} (CA5 / LLM-S12-H02), y encola el evento en
 * el outbox del topic {@link KafkaTopics#LLM_EVENTS}. */
@Component
public class ModerationEventPublisher implements ModerationEventPublisherPort {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationEventPublisher.class);

  /** Bus de eventos local de Spring, para listeners internos
   * (auditoría/métricas). */
  private final ApplicationEventPublisher applicationEventPublisher;
  /** Cliente de notificación real al alumno afectado. */
  private final ModerationNotificationClient notificationClient;
  /** Productor Kafka con outbox transaccional para la publicación asíncrona a la
   * plataforma. */
  private final KafkaEventProducer kafkaEventProducer;

  /** @param applicationEventPublisherParam bus de eventos local de Spring
   * @param notificationClientParam cliente de notificación real al alumno
   * @param kafkaEventProducerParam productor Kafka con outbox transaccional */
  public ModerationEventPublisher(
      ApplicationEventPublisher applicationEventPublisherParam,
      ModerationNotificationClient notificationClientParam,
      KafkaEventProducer kafkaEventProducerParam) {
    this.applicationEventPublisher = applicationEventPublisherParam;
    this.notificationClient = notificationClientParam;
    this.kafkaEventProducer = kafkaEventProducerParam;
  }

  /** Publica el evento localmente, notifica al alumno y lo encola para Kafka
   * pensado para extensión: subclases deben preservar los tres pasos y su
   * orden.
   * @param event evento de desbloqueo de mensaje a publicar */
  @Override
  public void publishMessageUnblocked(ModerationResolutionDomainEvent event) {
    LOG.info(
        "Publicando evento de dominio '{}' [eventId={}, messageId={}, incidentId={}, courseId={},"
            + " resolvedBy={}, resolution={}]",
        event.getEventType(),
        event.getEventId(),
        event.getMessageId(),
        event.getIncidentId(),
        event.getCourseId(),
        event.getResolvedBy(),
        event.getResolution());

    applicationEventPublisher.publishEvent(event);
    notificationClient.notifyMessageUnblocked(event);
    enqueueKafkaEvent(event);
  }

  private void enqueueKafkaEvent(ModerationResolutionDomainEvent event) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("messageId", event.getMessageId());
    payload.put("incidentId", event.getIncidentId());
    payload.put("courseId", event.getCourseId());
    payload.put("userId", event.getUserId());
    payload.put("resolvedBy", event.getResolvedBy());
    payload.put("resolution", event.getResolution());
    payload.put("resolutionReason", event.getResolutionReason());

    kafkaEventProducer.enqueue(
        KafkaTopics.LLM_EVENTS, event.getMessageId(), event.getEventType(), payload);
  }

  /** EP-08 (H01-05): veredicto diferido al outbox Kafka, sin el texto del
   * candidato; sin relay (modo mock) el outbox se escribe igual y nunca falla.
   * @param event veredicto final que reemplaza al {@code PENDING} */
  @Override
  public void publishDecisionResolved(ModerationDecisionResolvedEvent event) {
    LOG.info(
        "Publicando veredicto diferido '{}' [message_id={}, decision={}, severity={}, decision_id={}]",
        "MODERATION_DECISION_RESOLVED",
        LogSafe.value(event.messageId()),
        event.decision(),
        event.severity(),
        event.decisionId());

    Map<String, Object> payload = new LinkedHashMap<>();
    // snake_case: regla de proyecto para lo que cruza entre equipos
    // (contrato de moderación, sección 1).
    payload.put("message_id", event.messageId());
    payload.put("decision", event.decision());
    payload.put("severity", event.severity());
    payload.put("category", event.category());
    payload.put("decision_id", event.decisionId());
    payload.put("resolved_at", event.resolvedAt().toString());

    kafkaEventProducer.enqueue(
        KafkaTopics.LLM_EVENTS, event.messageId(), "MODERATION_DECISION_RESOLVED", payload);
  }

  /** Vencimiento de un candidato PENDING al outbox Kafka, sin texto.
   * @param event candidato que nadie pudo resolver */
  @Override
  public void publishDecisionExpired(ModerationDecisionExpiredEvent event) {
    LOG.info(
        "Publicando vencimiento '{}' [message_id={}, decision_id={}]",
        "MODERATION_DECISION_EXPIRED",
        LogSafe.value(event.messageId()),
        event.decisionId());

    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("message_id", event.messageId());
    payload.put("decision_id", event.decisionId());
    payload.put("expired_at", event.expiredAt().toString());

    kafkaEventProducer.enqueue(
        KafkaTopics.LLM_EVENTS, event.messageId(), "MODERATION_DECISION_EXPIRED", payload);
  }
}
