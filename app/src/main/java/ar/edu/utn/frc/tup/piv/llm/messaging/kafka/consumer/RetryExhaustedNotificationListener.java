package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationScopePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RecipientDirectoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CorrelationFactory;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Kind;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.PermanentNotificationException;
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

/** Encola avisos a admin y docentes ante reintentos agotados (D-119).
 * El outbox deduplica por evento y destinatario sin divulgar el proveedor. */
@Component
@ConditionalOnProperty(prefix = "llm", name = {"kafka.enabled", "notifications.enabled"},
    havingValue = "true")
public class RetryExhaustedNotificationListener {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(RetryExhaustedNotificationListener.class);
  /** Grupo consumidor propio dentro del tópico compartido. */
  static final String CONSUMER_GROUP = "llm-service-retry-exhausted-notifications";
  /** Tipo de evento publicado al agotarse los reintentos de una diferida. */
  static final String SCORE_DEFERRED_RETRY_EXHAUSTED = KafkaTopics.SCORE_DEFERRED_RETRY_EXHAUSTED;
  /** Motivo ciego con el que se descarta un mensaje que no es JSON. */
  static final String EVENT_JSON_INVALID = "EVENT_JSON_INVALID";
  /** Motivo ciego con el que se descarta un envelope sin {@code eventId} UUID. */
  static final String EVENT_ID_INVALID = "EVENT_ID_INVALID";
  /** Motivo ciego con el que se descarta un evento sin intento o alcance. */
  static final String RETRY_EXHAUSTED_PAYLOAD_INVALID = "RETRY_EXHAUSTED_PAYLOAD_INVALID";
  /** Motivo de la excepción reintentable con tope cuando el intento diferido no
   * es visible todavía (carrera entre el enqueue y el relay del outbox). */
  static final String RETRY_EXHAUSTED_SCOPE_NOT_VISIBLE = "RETRY_EXHAUSTED_SCOPE_NOT_VISIBLE";
  /** Cabecera con el identificador de request propagado. */
  private static final String REQUEST_ID_HEADER = "X-Request-Id";
  /** Cabecera con el trace context W3C propagado. */
  private static final String TRACEPARENT_HEADER = "traceparent";

  /** Fábrica única de correlación para los caminos sin cabeceras válidas. */
  private final CorrelationFactory correlationFactory;
  /** Directorio autorizado que resuelve destinatarios por rol y alcance. */
  private final RecipientDirectoryPort recipients;
  /** Alcance persistido de cada intento diferido. */
  private final DeferredEvaluationScopePort evaluationScope;
  /** Puerto que encola la notificación en el outbox del servicio. */
  private final NotificationPort notifications;
  /** Destino blindado de eventos mal formados o fuera de contrato. */
  private final DeadLetterPublisher deadLetterPublisher;
  /** Parser del envelope del evento recibido. */
  private final ObjectMapper mapper;

  /** @param recipientsParam directorio autorizado de destinatarios
   * @param evaluationScopeParam alcance persistido del intento diferido
   * @param notificationsParam puerto de notificación durable
   * @param deadLetterPublisherParam destino de eventos inválidos
   * @param mapperParam parser del envelope del evento
   * @param correlationFactoryParam fábrica única de correlación */
  public RetryExhaustedNotificationListener(
      RecipientDirectoryPort recipientsParam,
      DeferredEvaluationScopePort evaluationScopeParam,
      NotificationPort notificationsParam,
      DeadLetterPublisher deadLetterPublisherParam,
      ObjectMapper mapperParam,
      CorrelationFactory correlationFactoryParam) {
    this.correlationFactory = correlationFactoryParam;
    this.recipients = recipientsParam;
    this.evaluationScope = evaluationScopeParam;
    this.notifications = notificationsParam;
    this.deadLetterPublisher = deadLetterPublisherParam;
    this.mapper = mapperParam;
  }

  /** Encola avisos de reintentos; fallos transitorios se reintentan.
   * @param rawValue cuerpo crudo del mensaje Kafka (el envelope serializado)
   * @param key clave del mensaje Kafka, con el curso/cohorte de respaldo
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
      deadLetter(key, EVENT_JSON_INVALID, rawValue);
      return;
    }

    String eventType = envelope.path("event_type").asText(null);
    if (!SCORE_DEFERRED_RETRY_EXHAUSTED.equals(eventType)) {
      return;
    }

    UUID eventId = uuid(envelope.get("event_id"));
    if (eventId == null) {
      deadLetter(key, EVENT_ID_INVALID, rawValue);
      return;
    }

    if (!SCORE_DEFERRED_RETRY_EXHAUSTED.equals(eventType)) {
      LOG.debug(
          "Evento ignorado por el consumidor de reintentos [eventId={}, eventType={}]",
          eventId,
          eventType);
      return;
    }

    JsonNode payload = envelope.path("payload");
    UUID attemptId = uuid(payload.path("attempt_id"));
    if (attemptId == null) {
      deadLetter(key, RETRY_EXHAUSTED_PAYLOAD_INVALID, rawValue);
      return;
    }
    UUID courseCohortId = scopedCourse(attemptId, payload, key);
    if (courseCohortId == null) {
      deadLetter(key, RETRY_EXHAUSTED_PAYLOAD_INVALID, rawValue);
      return;
    }

    CorrelationFactory.Correlation resolved =
        correlationFactory.resolve(requestId, traceparent, eventId);
    Correlation correlation = new Correlation(resolved.requestId(), resolved.traceparent());
    try {
      notifyRole(eventId, courseCohortId, Role.ADMIN, attemptId, correlation);
      notifyRole(eventId, courseCohortId, Role.TEACHER, attemptId, correlation);
    } catch (PermanentNotificationException permanent) {
      LOG.warn(
          "Notificación de reintentos agotados descartada a dead-letter"
              + " [eventId={}, reason={}]",
          eventId,
          permanent.reason());
      deadLetter(key, permanent.reason(), rawValue);
      return;
    }
    LOG.info(
        "Aviso de reintentos agotados encolado [eventId={}, attemptId={}]", eventId, attemptId);
  }

  private void notifyRole(
      UUID eventId,
      UUID courseCohortId,
      Role role,
      UUID attemptId,
      Correlation correlation) {
    List<UUID> resolved = recipients.resolve(courseCohortId, role, null, correlation);
    Set<UUID> unique = resolved == null ? Set.of() : new LinkedHashSet<>(resolved);
    for (UUID recipientId : unique) {
      boolean persisted =
          notifications.request(
              notification(eventId, courseCohortId, recipientId, role, attemptId),
              correlation);
      if (!persisted) {
        LOG.debug(
            "Notificación ya registrada [eventId={}, kind={}, role={}]",
            eventId,
            Kind.SCORE_DEFERRED_RETRY_EXHAUSTED,
            role);
      }
    }
  }

  private static NotificationRequest notification(
      UUID eventId, UUID courseCohortId, UUID recipientId, Role role, UUID attemptId) {
    return new NotificationRequest(
        eventId, Kind.SCORE_DEFERRED_RETRY_EXHAUSTED, courseCohortId, recipientId, role, attemptId);
  }

  /** Resuelve la cohorte del intento persistido.
   * @param attemptId intento que originó el hecho
   * @param payload nodo {@code payload} del evento
   * @param key clave del mensaje Kafka, con el curso/cohorte de respaldo
   * @return la cohorte, o {@code null} si el dato es foráneo; reintenta
   *     (excepción normal) si el intento todavía no es visible */
  private UUID scopedCourse(UUID attemptId, JsonNode payload, String key) {
    UUID stored = evaluationScope.findCourseCohortId(attemptId).orElse(null);
    if (stored == null) {
      throw new IllegalStateException(RETRY_EXHAUSTED_SCOPE_NOT_VISIBLE);
    }
    UUID declared = uuid(payload.path("course_cohort_id"));
    UUID keyed = uuidOrNull(key);
    if ((declared != null && !declared.equals(stored))
        || (keyed != null && !keyed.equals(stored))) {
      return null;
    }
    return stored;
  }

  /** @param key clave del mensaje Kafka, si viene informada
   * @param reason motivo ciego del descarte
   * @param rawValue cuerpo crudo del mensaje, para que el descarte sea replayable */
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
