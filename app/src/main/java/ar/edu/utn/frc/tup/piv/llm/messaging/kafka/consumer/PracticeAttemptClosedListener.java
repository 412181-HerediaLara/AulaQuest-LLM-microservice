package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Consumidor idempotente (LLM-EP01-H07) de {@code practice.events} / eventType
 * {@code ATTEMPT_CLOSED}, que hoy publica practice-service (Tema 05). Valida
 * el envelope común, aplica CA2-CA4 (deduplicación + dead-letter en la tabla
 * {@code event_dead_letter}) y por cada intento cerrado dispara la evaluación
 * ({@link AttemptEvaluationService}), que publica el score en {@code
 * evaluation.events}. <p>Corre en una sola transacción: la reserva. */
@Component
@ConditionalOnProperty(prefix = "llm.kafka", name = "enabled", havingValue = "true")
public class PracticeAttemptClosedListener {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(PracticeAttemptClosedListener.class);
  /** Grupo consumidor bajo el cual se registra la deduplicación de eventos. */
  private static final String CONSUMER_GROUP = "llm-service";
  /** Valor de `eventType` que dispara la evaluación del intento. */
  static final String ATTEMPT_CLOSED = "ATTEMPT_CLOSED";

  /** Deduplicación del lado consumidor. */
  private final KafkaConsumedEventsRepository consumedEvents;
  /** Destino de los eventos mal formados o inválidos. */
  private final DeadLetterPublisher deadLetterPublisher;
  /** Servicio que dispara la evaluación del intento cerrado. */
  private final AttemptEvaluationService evaluation;
  /** Usado para parsear el envelope del evento recibido. */
  private final ObjectMapper mapper;

  /** @param consumedEventsParam repositorio de deduplicación de eventos
   * @param deadLetterPublisherParam destino de eventos inválidos
   * @param evaluationParam servicio que evalúa el intento cerrado
   * @param mapperParam parser del envelope del evento */
  public PracticeAttemptClosedListener(
      KafkaConsumedEventsRepository consumedEventsParam,
      DeadLetterPublisher deadLetterPublisherParam,
      AttemptEvaluationService evaluationParam,
      ObjectMapper mapperParam) {
    this.consumedEvents = consumedEventsParam;
    this.deadLetterPublisher = deadLetterPublisherParam;
    this.evaluation = evaluationParam;
    this.mapper = mapperParam;
  }

  /** Valida, dedupe y procesa un evento de {@code practice.events}: si es
   * {@code ATTEMPT_CLOSED} y el payload es válido, dispara la evaluación del
   * intento; en cualquier otro caso de evento mal formado o inválido lo envía
   * a dead-letter. No hay puntos de extensión pensados para subclases.
   * @param rawValue cuerpo crudo del mensaje Kafka (el envelope serializado)
   * @param key clave del mensaje Kafka, si viene informada */
  @KafkaListener(topics = KafkaTopics.PRACTICE_EVENTS, groupId = CONSUMER_GROUP)
  @Transactional
  public void onMessage(
      @Payload String rawValue,
      @Header(value = "kafka_receivedMessageKey", required = false) String key) {
    JsonNode envelope;
    try {
      envelope = mapper.readTree(rawValue);
    } catch (Exception malformed) {
      deadLetterPublisher.send(
          KafkaTopics.PRACTICE_EVENTS, key, rawValue, "JSON malformado: " + malformed.getMessage());
      return;
    }

    JsonNode eventIdNode = envelope.get("eventId");
    if (eventIdNode == null || eventIdNode.isNull() || eventIdNode.asText().isBlank()) {
      deadLetterPublisher.send(KafkaTopics.PRACTICE_EVENTS, key, rawValue, "Evento sin eventId");
      return;
    }

    UUID eventId;
    try {
      eventId = UUID.fromString(eventIdNode.asText());
    } catch (IllegalArgumentException notUuid) {
      deadLetterPublisher.send(
          KafkaTopics.PRACTICE_EVENTS, key, rawValue, "eventId no es un UUID válido");
      return;
    }

    if (!hasValidEventVersion(envelope)) {
      deadLetterPublisher.send(
          KafkaTopics.PRACTICE_EVENTS, key, rawValue, "eventVersion ausente o no es un entero >= 1");
      return;
    }

    String eventType = envelope.path("eventType").asText(null);
    boolean isNew =
        consumedEvents.tryReserve(eventId, KafkaTopics.PRACTICE_EVENTS, eventType, CONSUMER_GROUP);
    if (!isNew) {
      LOG.info("Evento duplicado ignorado [eventId={}, eventType={}]", eventId, eventType);
      return;
    }

    if (!ATTEMPT_CLOSED.equals(eventType)) {
      LOG.info("Evento ignorado [eventId={}, eventType={}]", eventId, eventType);
      return;
    }
    ClosedAttempt attempt = closedAttempt(envelope.path("payload"));
    if (attempt == null) {
      deadLetterPublisher.send(
          KafkaTopics.PRACTICE_EVENTS,
          key,
          rawValue,
          "ATTEMPT_CLOSED sin attemptId, courseCohortId, learnerId o transcript válidos");
      return;
    }
    evaluation.evaluate(attempt);
    LOG.info(
        "Evento procesado [eventId={}, eventType={}, attemptId={}]",
        eventId,
        eventType,
        attempt.attemptId());
  }

  /** @param envelope envelope del evento recibido
   * @return true si {@code eventVersion} es un entero JSON mayor o igual a 1 */
  private static boolean hasValidEventVersion(JsonNode envelope) {
    JsonNode version = envelope.path("eventVersion");
    return version.isIntegralNumber() && version.canConvertToInt() && version.intValue() >= 1;
  }

  /** @param payload nodo `payload` del evento `ATTEMPT_CLOSED`
   * @return el intento cerrado, o null */
  private static ClosedAttempt closedAttempt(JsonNode payload) {
    try {
      JsonNode transcript = payload.path("transcript");
      if (!transcript.isArray()) {
        return null;
      }
      return new ClosedAttempt(
          uuid(payload, "attemptId"),
          uuid(payload, "courseCohortId"),
          uuid(payload, "learnerId"),
          transcript);
    } catch (IllegalArgumentException notUuid) {
      return null;
    }
  }

  private static UUID uuid(JsonNode payload, String field) {
    return UUID.fromString(payload.path(field).asText(""));
  }
}
