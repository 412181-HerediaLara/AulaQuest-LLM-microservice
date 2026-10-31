package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.messaging;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.LogSafe;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionExpiredEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionResolvedEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Adaptador de infraestructura para publicar los eventos de moderación
 * (EP-08: veredicto diferido y vencimiento). Encola cada evento en el outbox
 * del topic {@link KafkaTopics#LLM_EVENTS}; no notifica a nadie por HTTP. */
@Component
public class ModerationEventPublisher implements ModerationEventPublisherPort {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationEventPublisher.class);

  /** Bus de eventos local de Spring, para listeners internos
   * (auditoría/métricas). */
  private final ApplicationEventPublisher applicationEventPublisher;
  /** Productor Kafka con outbox transaccional para la publicación asíncrona a la
   * plataforma. */
  private final KafkaEventProducer kafkaEventProducer;
  /** Decisiones guardadas: dan el curso, y con él la organización, de cada evento. */
  private final ModerationDecisionRepositoryPort decisions;

  /** @param applicationEventPublisherParam bus de eventos local de Spring
   * @param kafkaEventProducerParam productor Kafka con outbox transaccional
   * @param decisionsParam decisiones guardadas, para el curso de cada evento */
  public ModerationEventPublisher(
      ApplicationEventPublisher applicationEventPublisherParam,
      KafkaEventProducer kafkaEventProducerParam,
      ModerationDecisionRepositoryPort decisionsParam) {
    this.applicationEventPublisher = applicationEventPublisherParam;
    this.kafkaEventProducer = kafkaEventProducerParam;
    this.decisions = decisionsParam;
  }

  /** @param messageId clave del mensaje decidido
   * @return su curso, o {@code null} si no tiene (evento sin organización) */
  private String courseOf(String messageId) {
    return decisions.findCourseIdByKey(messageId).orElse(null);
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
    if (event.diagnosticCode() != null) {
      payload.put("diagnostic_code", event.diagnosticCode());
    }

    kafkaEventProducer.enqueueForCourse(
        KafkaTopics.LLM_EVENTS, event.messageId(), "MODERATION_DECISION_RESOLVED", payload,
        courseOf(event.messageId()));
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
    if (event.diagnosticCode() != null) {
      payload.put("diagnostic_code", event.diagnosticCode());
    }

    kafkaEventProducer.enqueueForCourse(
        KafkaTopics.LLM_EVENTS, event.messageId(), "MODERATION_DECISION_EXPIRED", payload,
        courseOf(event.messageId()));
  }
}
