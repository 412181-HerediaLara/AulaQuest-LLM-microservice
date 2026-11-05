package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RecipientDirectoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IncidentAffectedCoursesPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CorrelationFactory;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Kind;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Encola avisos a admin y docentes por incidentes del evaluador.
 * Recupera las cohortes afectadas desde la cola propia y el evento. */
@Component
@ConditionalOnProperty(prefix = "llm", name = {"kafka.enabled", "notifications.enabled"},
    havingValue = "true")
public class IncidentNotificationListener {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(IncidentNotificationListener.class);
  /** Grupo consumidor propio: el tópico lo comparten varios consumidores y la
   * deduplicación durable vive en el outbox, no en una PK de evento único. */
  static final String CONSUMER_GROUP = "llm-service-incident-notifications";
  /** Tipo de evento publicado al abrirse un incidente de evaluador. */
  static final String EVALUATOR_UNAVAILABLE = KafkaTopics.EVALUATOR_UNAVAILABLE;
  /** Tipo de evento publicado al resolverse un incidente de evaluador. */
  static final String EVALUATOR_RECOVERED = KafkaTopics.EVALUATOR_RECOVERED;
  /** Motivo ciego con el que se descarta un mensaje que no es JSON. */
  static final String EVENT_JSON_INVALID = "EVENT_JSON_INVALID";
  /** Motivo ciego con el que se descarta un envelope sin {@code eventId} UUID. */
  static final String EVENT_ID_INVALID = "EVENT_ID_INVALID";
  /** Motivo ciego con el que se descarta un evento de incidente sin alcance. */
  static final String INCIDENT_PAYLOAD_INVALID = "INCIDENT_PAYLOAD_INVALID";
  /** Cabecera con el identificador de request propagado. */
  private static final String REQUEST_ID_HEADER = "X-Request-Id";
  /** Cabecera con el trace context W3C propagado. */
  private static final String TRACEPARENT_HEADER = "traceparent";

  /** Fábrica única de correlación para los caminos sin cabeceras válidas. */
  private final CorrelationFactory correlationFactory;
  /** Directorio autorizado que resuelve destinatarios por rol y alcance. */
  private final RecipientDirectoryPort recipients;
  /** Consulta las cohortes afectadas conservadas por incidente. */
  private final IncidentAffectedCoursesPort affectedCourses;
  /** Puerto que encola la notificación en el outbox del servicio. */
  private final NotificationPort notifications;
  /** Destino blindado de eventos mal formados o fuera de contrato. */
  private final DeadLetterPublisher deadLetterPublisher;
  /** Parser del envelope del evento recibido. */
  private final ObjectMapper mapper;

  /** @param recipientsParam directorio autorizado de destinatarios
   * @param affectedCoursesParam cohortes conservadas para el incidente
   * @param notificationsParam puerto de notificación durable
   * @param deadLetterPublisherParam destino de eventos inválidos
   * @param mapperParam parser del envelope del evento
   * @param correlationFactoryParam fábrica única de correlación */
  public IncidentNotificationListener(
      RecipientDirectoryPort recipientsParam,
      IncidentAffectedCoursesPort affectedCoursesParam,
      NotificationPort notificationsParam,
      DeadLetterPublisher deadLetterPublisherParam,
      ObjectMapper mapperParam,
      CorrelationFactory correlationFactoryParam) {
    this.correlationFactory = correlationFactoryParam;
    this.recipients = recipientsParam;
    this.affectedCourses = affectedCoursesParam;
    this.notifications = notificationsParam;
    this.deadLetterPublisher = deadLetterPublisherParam;
    this.mapper = mapperParam;
  }

  /** Encola avisos de incidente; fallos transitorios se reintentan.
   * @param rawValue cuerpo crudo del mensaje Kafka (el envelope serializado)
   * @param key clave del mensaje Kafka, que lleva el curso/cohorte del hecho
   * @param requestId cabecera {@code X-Request-Id} propagada, si viene
   * @param traceparent cabecera {@code traceparent} propagada, si viene */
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
      deadLetter(rawValue, key, EVENT_JSON_INVALID);
      return;
    }

    String eventType = envelope.path("event_type").asText(null);
    if (!EVALUATOR_UNAVAILABLE.equals(eventType) && !EVALUATOR_RECOVERED.equals(eventType)) {
      return;
    }

    UUID eventId = uuid(envelope.get("event_id"));
    if (eventId == null) {
      deadLetter(rawValue, key, EVENT_ID_INVALID);
      return;
    }

    JsonNode payload = envelope.path("payload");
    CorrelationFactory.Correlation resolved =
        correlationFactory.resolve(requestId, traceparent, eventId);
    Correlation correlation = new Correlation(resolved.requestId(), resolved.traceparent());
    if (EVALUATOR_UNAVAILABLE.equals(eventType)) {
      handleUnavailable(eventId, payload, key, correlation, rawValue);
    } else if (EVALUATOR_RECOVERED.equals(eventType)) {
      handleRecovered(eventId, payload, key, correlation, rawValue);
    } else {
      LOG.debug(
          "Evento ignorado por el consumidor de incidentes [eventId={}, eventType={}]",
          eventId,
          eventType);
    }
  }

  private void handleUnavailable(
      UUID eventId, JsonNode payload, String key, Correlation correlation, String rawValue) {
    UUID incidentId = uuid(payload.path("incident_id"));
    if (incidentId == null) {
      deadLetter(rawValue, key, INCIDENT_PAYLOAD_INVALID);
      return;
    }
    Set<UUID> courses = scopedCourses(incidentId, payload, key);
    if (courses.isEmpty()) {
      deadLetter(rawValue, key, INCIDENT_PAYLOAD_INVALID);
      return;
    }
    for (UUID courseCohortId : courses) {
      notify(incidentId, Kind.EVALUATOR_UNAVAILABLE, courseCohortId, incidentId, correlation);
    }
    LOG.info(
        "Alerta de evaluador no disponible encolada [eventId={}, incidentId={}]", eventId, incidentId);
  }

  private void handleRecovered(
      UUID eventId, JsonNode payload, String key, Correlation correlation, String rawValue) {
    UUID incidentId = uuid(payload.path("incident_id"));
    if (incidentId == null) {
      deadLetter(rawValue, key, INCIDENT_PAYLOAD_INVALID);
      return;
    }
    Set<UUID> courses = scopedCourses(incidentId, payload, key);
    if (courses.isEmpty()) {
      deadLetter(rawValue, key, INCIDENT_PAYLOAD_INVALID);
      return;
    }
    for (UUID courseCohortId : courses) {
      notify(incidentId, Kind.EVALUATOR_RECOVERED, courseCohortId, incidentId, correlation);
    }
    LOG.info(
        "Aviso de recuperación de evaluador encolado [eventId={}, incidentId={}]", eventId, incidentId);
  }

  private void notify(
      UUID sourceEventId, Kind kind, UUID courseCohortId, UUID subjectId, Correlation correlation) {
    notifyRole(sourceEventId, kind, courseCohortId, Role.ADMIN, subjectId, correlation);
    notifyRole(sourceEventId, kind, courseCohortId, Role.TEACHER, subjectId, correlation);
  }

  private void notifyRole(
      UUID sourceEventId,
      Kind kind,
      UUID courseCohortId,
      Role role,
      UUID subjectId,
      Correlation correlation) {
    List<UUID> resolved = recipients.resolve(courseCohortId, role, null, correlation);
    Set<UUID> unique = resolved == null ? Set.of() : new LinkedHashSet<>(resolved);
    for (UUID recipientId : unique) {
      boolean persisted =
          notifications.request(
              notification(sourceEventId, kind, courseCohortId, recipientId, role, subjectId),
              correlation);
      if (!persisted) {
        LOG.debug(
            "Notificación ya registrada [sourceEventId={}, kind={}, role={}]",
            sourceEventId,
            kind,
            role);
      }
    }
  }

  private static NotificationRequest notification(
      UUID sourceEventId,
      Kind kind,
      UUID courseCohortId,
      UUID recipientId,
      Role role,
      UUID subjectId) {
    return new NotificationRequest(
        sourceEventId, kind, courseCohortId, recipientId, role, subjectId);
  }

  /** @param incidentId incidente al que pertenecen las evaluaciones
   * @param payload nodo {@code payload} del evento
   * @param key clave del mensaje Kafka, con el curso/cohorte de respaldo
   * @return cohortes afectadas persistidas, o vacío si el evento declara una
   *     cohorte fuera del alcance del incidente */
  private Set<UUID> scopedCourses(UUID incidentId, JsonNode payload, String key) {
    List<UUID> stored = affectedCourses.findAffectedCourses(incidentId);
    if (stored == null || stored.isEmpty()) {
      return Set.of();
    }
    Set<UUID> courses = new LinkedHashSet<>(stored);
    UUID declared = uuid(payload.path("course_cohort_id"));
    UUID keyed = uuidOrNull(key);
    if ((declared != null && !courses.contains(declared))
        || (keyed != null && !courses.contains(keyed))) {
      return Set.of();
    }
    return courses;
  }

  /** @param rawValue cuerpo crudo del mensaje consumido, conservado para
   *     investigacion y reproceso
   * @param key clave del mensaje Kafka, si viene informada
   * @param reason motivo ciego del descarte */
  private void deadLetter(String rawValue, String key, String reason) {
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
