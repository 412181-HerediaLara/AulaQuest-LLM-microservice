package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.SkillIncidentCloneRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.SkillIncidentCloneRepository.AuditContext;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.SkillIncidentCloneRepository.CloneLink;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RecipientDirectoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CorrelationFactory;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Kind;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Consumidor de {@code SKILL_INCIDENT_OPENED} (D-122, D-123).
 * Marca transitivamente todos los clones de la versión origen en
 * {@code evaluator_skill_clone_audits} sin cambiar su {@code state} y encola
 * el aviso al autor de cada clon por el outbox transaccional. */
@Component
@ConditionalOnProperty(prefix = "llm", name = {"kafka.enabled", "notifications.enabled"},
    havingValue = "true")
public class SkillIncidentCloneListener {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(SkillIncidentCloneListener.class);
  /** Grupo propio: el tópico lo comparten varios consumidores. */
  static final String CONSUMER_GROUP = "llm-service-skill-incident-clones";
  /** Tipo de evento que abre un incidente sobre una versión de skill. */
  static final String SKILL_INCIDENT_OPENED = "SKILL_INCIDENT_OPENED";
  /** Motivo ciego de descarte de un mensaje que no es JSON. */
  static final String JSON_INVALID = "SKILL_INCIDENT_JSON_INVALID";
  /** Motivo ciego de descarte de un envelope sin {@code eventId} UUID. */
  static final String EVENT_ID_INVALID = "SKILL_INCIDENT_EVENT_ID_INVALID";
  /** Motivo ciego de descarte de un incidente sin alcance o linaje. */
  static final String PAYLOAD_INVALID = "SKILL_INCIDENT_PAYLOAD_INVALID";
  /** Motivo ciego de descarte de un incidente cuya cohorte del payload no
   * coincide con la clave de partición del mensaje. */
  static final String COHORT_KEY_MISMATCH = "SKILL_INCIDENT_COHORT_KEY_MISMATCH";
  /** Cabecera con el identificador de request propagado. */
  private static final String REQUEST_ID_HEADER = "X-Request-Id";
  /** Cabecera con el trace context W3C propagado. */
  private static final String TRACEPARENT_HEADER = "traceparent";

  /** Fábrica única de correlación para los caminos sin cabeceras válidas. */
  private final CorrelationFactory correlationFactory;
  /** Repositorio de linaje y auditoría de clones. */
  private final SkillIncidentCloneRepository clones;
  /** Directorio autorizado que resuelve al autor del clon. */
  private final RecipientDirectoryPort recipients;
  /** Puerto que encola la notificación en el outbox del servicio. */
  private final NotificationPort notifications;
  /** Destino blindado de eventos mal formados o fuera de contrato. */
  private final DeadLetterPublisher deadLetterPublisher;
  /** Parser del envelope del evento recibido. */
  private final ObjectMapper mapper;

  /** @param clonesParam linaje y auditoría de clones
   * @param recipientsParam directorio autorizado de destinatarios
   * @param notificationsParam puerto de notificación durable
   * @param deadLetterPublisherParam destino de eventos inválidos
   * @param mapperParam parser del envelope del evento
   * @param correlationFactoryParam fábrica única de correlación */
  public SkillIncidentCloneListener(
      SkillIncidentCloneRepository clonesParam,
      RecipientDirectoryPort recipientsParam,
      NotificationPort notificationsParam,
      DeadLetterPublisher deadLetterPublisherParam,
      ObjectMapper mapperParam,
      CorrelationFactory correlationFactoryParam) {
    this.correlationFactory = correlationFactoryParam;
    this.clones = clonesParam;
    this.recipients = recipientsParam;
    this.notifications = notificationsParam;
    this.deadLetterPublisher = deadLetterPublisherParam;
    this.mapper = mapperParam;
  }

  /** @param rawValue cuerpo crudo del mensaje Kafka
   * @param key clave del mensaje Kafka, con el curso/cohorte
   * @param requestId cabecera {@code X-Request-Id} propagada
   * @param traceparent cabecera {@code traceparent} propagada */
  @KafkaListener(topics = KafkaTopics.LLM_EVENTS, groupId = CONSUMER_GROUP,
      containerFactory = "f5NotificationKafkaListenerContainerFactory",
      properties = "auto.offset.reset=latest")
  @Transactional
  public void onMessage(
      @Payload String rawValue,
      @Header(value = "kafka_receivedMessageKey", required = false) String key,
      @Header(value = REQUEST_ID_HEADER, required = false) String requestId,
      @Header(value = TRACEPARENT_HEADER, required = false) String traceparent) {
    JsonNode envelope;
    try {
      envelope = mapper.readTree(rawValue);
    } catch (Exception malformed) {
      deadLetter(key, JSON_INVALID, rawValue);
      return;
    }

    String eventType = envelope.path("event_type").asText(null);
    if (!SKILL_INCIDENT_OPENED.equals(eventType)) {
      return;
    }

    UUID eventId = uuid(envelope.get("event_id"));
    if (eventId == null) {
      deadLetter(key, EVENT_ID_INVALID, rawValue);
      return;
    }

    if (!SKILL_INCIDENT_OPENED.equals(eventType)) {
      LOG.debug(
          "Evento ignorado por el consumidor de clones [eventId={}, eventType={}]",
          eventId,
          eventType);
      return;
    }

    JsonNode payload = envelope.path("payload");
    UUID incidentId = uuid(payload.path("incident_id"));
    UUID originSkillVersionId = uuid(payload.path("origin_skill_version_id"));
    UUID courseCohortId = uuid(payload.path("course_cohort_id"));
    if (incidentId == null || originSkillVersionId == null || courseCohortId == null) {
      deadLetter(key, PAYLOAD_INVALID, rawValue);
      return;
    }

    UUID keyedCohortId = uuidOrNull(key);
    if (keyedCohortId != null && !keyedCohortId.equals(courseCohortId)) {
      deadLetter(key, COHORT_KEY_MISMATCH, rawValue);
      return;
    }

    CorrelationFactory.Correlation resolved =
        correlationFactory.resolve(requestId, traceparent, eventId);
    propagate(
        eventId, incidentId, originSkillVersionId,
        new Correlation(resolved.requestId(), resolved.traceparent()));
  }

  private void propagate(
      UUID eventId, UUID incidentId, UUID originSkillVersionId, Correlation correlation) {
    List<CloneLink> descendants = clones.findDescendants(originSkillVersionId);
    int marked = 0;
    for (CloneLink link : descendants) {
      if (markAndNotify(eventId, incidentId, originSkillVersionId, link, correlation)) {
        marked++;
      }
    }
    LOG.info(
        "Incidente de skill propagado a clones [eventId={}, incidentId={}, clones={}]",
        eventId,
        incidentId,
        marked);
  }

  private boolean markAndNotify(
      UUID eventId, UUID incidentId, UUID originSkillVersionId, CloneLink link,
      Correlation correlation) {
    AuditContext context =
        new AuditContext(correlation.requestId(), correlation.traceparent());
    boolean newlyMarked =
        clones.markForReview(incidentId, originSkillVersionId, link.cloneSkillVersionId(),
            link.courseCohortId(), context);
    if (link.authorUserId() != null) {
      // A previous delivery may have marked the clone while the directory
      // returned no author. Retry the notification; the outbox dedupes it.
      notifyAuthor(eventId, link, correlation);
    }
    return newlyMarked;
  }

  private void notifyAuthor(UUID eventId, CloneLink link, Correlation correlation) {
    List<UUID> authors =
        recipients.resolve(link.courseCohortId(), Role.CLONE_AUTHOR, link.authorUserId(),
            correlation);
    if (authors == null || authors.isEmpty()) {
      return;
    }
    for (UUID author : authors) {
      notifications.request(notification(eventId, link, author), correlation);
    }
  }

  private static NotificationRequest notification(UUID eventId, CloneLink link, UUID recipientId) {
    return new NotificationRequest(
        eventId, Kind.SKILL_CLONE_REVIEW_REQUIRED, link.courseCohortId(), recipientId,
        Role.CLONE_AUTHOR, link.cloneSkillVersionId());
  }

  /** @param key clave del mensaje Kafka, si viene informada
   * @param reason motivo ciego del descarte
   * @param rawValue cuerpo crudo del mensaje, conservado para que sea replayable */
  private void deadLetter(String key, String reason, String rawValue) {
    deadLetterPublisher.deadLetter(KafkaTopics.LLM_EVENTS, key, reason, rawValue);
  }

  /** @param node nodo con un UUID textual, puede faltar o venir nulo
   * @return el UUID, o {@code null} si el campo falta o no es un UUID */
  private static UUID uuid(JsonNode node) {
    return node == null ? null : uuidOrNull(node.asText(""));
  }

  /** @param value texto con un UUID, puede ser nulo
   * @return el UUID, o {@code null} si el texto falta o no es un UUID */
  private static UUID uuidOrNull(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException notUuid) {
      return null;
    }
  }
}
