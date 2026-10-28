package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAvailabilityService;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.AttemptClosedRejectionNotifier.RejectedMessage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Headers;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Consumidor idempotente (LLM-EP01-H07) de {@code ATTEMPT_CLOSED} en {@code
 * llm.events}, publicado por practice-service (Tema 05). Los demás eventType
 * del tópico (incluidos los propios) se ignoran sin reservar. Aplica CA2-CA4
 * (dedupe, {@code event_dead_letter} y {@code ATTEMPT_CLOSED_REJECTED}) y
 * dispara la evaluación sin mantener una transacción durante la IA. */
@Component
@ConditionalOnProperty(prefix = "llm.kafka", name = "enabled", havingValue = "true")
public class PracticeAttemptClosedListener {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(PracticeAttemptClosedListener.class);
  /** Grupo consumidor propio (contratos-kafka v2 §9: `tema-XX-service-group`). */
  static final String CONSUMER_GROUP = "tema-07-llm-service-group";
  /** Valor de `eventType` que dispara la evaluación del intento. */
  static final String ATTEMPT_CLOSED = "ATTEMPT_CLOSED";
  /** Forma de {@code producer} exigida por contratos-kafka §2. */
  private static final Pattern PRODUCER =
      Pattern.compile("^tema-\\d{2}-[a-z0-9]+(?:-[a-z0-9]+)*$");

  /** Deduplicación del lado consumidor. */
  private final KafkaConsumedEventsRepository consumedEvents;
  /** Deja en dead-letter los avisos inválidos y anuncia el rechazo a Tema 05. */
  private final AttemptClosedRejectionNotifier rejections;
  /** Servicio que dispara la evaluación del intento cerrado. */
  private final AttemptEvaluationService evaluation;
  /** Comprueba si hay calibración activa; si no, encola el intento (T751/T752). */
  private final EvaluationAvailabilityService availability;
  /** Usado para parsear el envelope del evento recibido. */
  private final ObjectMapper mapper;
  /** Deja en la cola de reintentos el intento cuya evaluación falla sin esperarlo. */
  private final AttemptEvaluationGuard guard;
  /** Solo las compuertas locales y la marca de consumo usan transacciones cortas. */
  private final TransactionTemplate transactions;
  /** Registra la organización dueña del curso que declara el evento. */
  private final EventCourseOwnership ownership;

  PracticeAttemptClosedListener(
      KafkaConsumedEventsRepository consumedEventsParam,
      AttemptClosedRejectionNotifier rejectionsParam,
      AttemptEvaluationService evaluationParam,
      EvaluationAvailabilityService availabilityParam,
      ObjectMapper mapperParam,
      AttemptEvaluationGuard guardParam,
      PlatformTransactionManager manager,
      EventCourseOwnership ownershipParam) {
    this.consumedEvents = consumedEventsParam;
    this.rejections = rejectionsParam;
    this.evaluation = evaluationParam;
    this.availability = availabilityParam;
    this.mapper = mapperParam;
    this.guard = guardParam;
    this.transactions = new TransactionTemplate(manager);
    this.ownership = ownershipParam;
  }

  /** Valida, dedupe y procesa un evento de {@code llm.events}: otro
   * eventType se ignora; un {@code ATTEMPT_CLOSED} (o un evento sin eventType)
   * mal formado va a dead-letter; uno válido dispara la evaluación.
   * @param rawValue cuerpo crudo del mensaje Kafka (el envelope serializado)
   * @param key clave del mensaje Kafka, si viene informada
   * @param headers headers del mensaje, con traceparent y X-Request-Id */
  @KafkaListener(topics = KafkaTopics.LLM_EVENTS, groupId = CONSUMER_GROUP)
  public void onMessage(
      @Payload String rawValue,
      @Header(value = "kafka_receivedMessageKey", required = false) String key,
      // Map y no dos @Header Object: a un parámetro Object Spring Kafka le
      // inyecta el
      // ConsumerRecord entero. Los valores llegan como String o byte[] según el
      // mapper.
      @Headers Map<String, Object> headers) {
    Correlation correlation =
        new Correlation(
            text(headers.get(IdentityHeaders.TRACEPARENT)),
            text(headers.get(IdentityHeaders.REQUEST_ID)));
    String previousRequest = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    String previousTrace = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
    // Correlación en el MDC desde el inicio: los rechazos se loguean con su
    // X-Request-Id y los SCORE_* que encole KafkaEventProducer la heredan.
    // Un header mal formado no entra al log.
    if (TraceContext.isValidRequestId(correlation.requestId())) {
      MDC.put(TraceContext.REQUEST_ID_MDC_KEY, correlation.requestId());
    }
    if (TraceContext.isValidTraceparent(correlation.traceparent())) {
      MDC.put(TraceContext.TRACEPARENT_MDC_KEY, correlation.traceparent());
    }
    try {
      process(rawValue, key, correlation);
    } finally {
      TraceContext.restoreMdc(TraceContext.REQUEST_ID_MDC_KEY, previousRequest);
      TraceContext.restoreMdc(TraceContext.TRACEPARENT_MDC_KEY, previousTrace);
    }
  }

  private void process(String rawValue, String key, Correlation correlation) {
    JsonNode envelope;
    try {
      envelope = mapper.readTree(rawValue);
    } catch (Exception malformed) {
      // Motivo fijo: el mensaje de Jackson puede citar un tramo del aviso.
      rejections.reject(
          new RejectedMessage(key, rawValue, null),
          AttemptClosedRejection.MALFORMED_JSON,
          "JSON malformado");
      return;
    }

    String eventType = envelope.path("event_type").asText(null);
    if (eventType != null && !ATTEMPT_CLOSED.equals(eventType)) {
      LOG.debug("Evento de otro tipo ignorado [eventType={}]", eventType);
      return;
    }

    RejectedMessage message = new RejectedMessage(key, rawValue, envelope);
    UUID eventId = eventId(envelope);
    Rejected rejected = rejection(envelope, eventId, correlation);
    if (rejected != null) {
      // Antes de reservar: si el bus lo reentrega, el rechazo se anuncia de
      // nuevo.
      rejections.reject(message, rejected.code(), rejected.deadLetterReason());
      return;
    }

    if (consumedEvents.wasConsumed(eventId)) {
      LOG.info("Evento duplicado ignorado [eventId={}, eventType={}]", eventId, eventType);
      return;
    }

    ClosedAttempt attempt = closedAttempt(envelope.path("payload"));
    String invalid = attempt == null
        ? "ATTEMPT_CLOSED sin attempt_id, course_cohort_id, learner_id o transcript válidos"
        : organizationRejection(envelope, attempt);
    if (invalid != null) {
      transactions.executeWithoutResult(status -> {
        rejections.reject(message, AttemptClosedRejection.INVALID_PAYLOAD, invalid);
        consumedEvents.tryReserve(eventId, KafkaTopics.LLM_EVENTS, eventType, CONSUMER_GROUP);
      });
      return;
    }
    // La compuerta va fuera del guard: si falla, el aviso se reentrega y no se
    // evalúa sin ella. La evaluación mantiene su claim durable (CA3 #367):
    // conserva lo que quedó pendiente para una recuperación con propietario
    // válido.
    boolean handled = Boolean.TRUE.equals(transactions.execute(status -> gateHandled(attempt, eventId, message)));
    if (!handled) {
      guard.run(attempt, () -> evaluate(attempt, eventId, eventType));
    }
    // El resultado y su outbox ya son durables. Una caída antes de esta marca
    // reentrega el evento, pero el claim/resultado existente impide otra
    // inferencia.
    transactions.executeWithoutResult(status ->
        consumedEvents.tryReserve(eventId, KafkaTopics.LLM_EVENTS, eventType, CONSUMER_GROUP));
  }

  // Sin organización válida en el envelope el curso no se registra y el aviso se descarta.
  private String organizationRejection(JsonNode envelope, ClosedAttempt attempt) {
    try {
      ownership.claim(envelope, attempt.courseCohortId());
      return null;
    } catch (EventCourseOwnership.MissingOrganizationException missing) {
      return "ATTEMPT_CLOSED " + missing.getMessage();
    }
  }

  // true si la compuerta resolvió el aviso y no hay que evaluarlo.
  private boolean gateHandled(ClosedAttempt attempt, UUID eventId, RejectedMessage message) {
    try {
      boolean queued =
          availability.queueWhenUnavailable(attempt.attemptId(), attempt.challengeId(), eventId);
      if (!queued) {
        return false;
      }
      LOG.info(
          "Evaluación encolada por falta de calibración [eventId={}, attemptId={}, challengeId={}]",
          eventId,
          attempt.attemptId(),
          attempt.challengeId());
    } catch (CalibrationNotAssignedException unassigned) {
      LOG.error(
          "Desafío sin calibración asignada, el intento no se evalúa [eventId={}, attemptId={},"
              + " challengeId={}]",
          eventId,
          attempt.attemptId(),
          attempt.challengeId());
      rejections.reject(
          message,
          AttemptClosedRejection.CALIBRATION_NOT_ASSIGNED,
          "Desafío sin calibración asignada: " + attempt.challengeId());
    }
    return true;
  }

  private void evaluate(ClosedAttempt attempt, UUID eventId, String eventType) {
    evaluation.evaluate(attempt);
    LOG.info(
        "Evento procesado [eventId={}, eventType={}, attemptId={}]",
        eventId,
        eventType,
        attempt.attemptId());
  }

  /** Además de eventId y eventVersion, exige timestamp ISO-8601 UTC, producer
   * tema-XX-service-name y los headers traceparent (W3C) y X-Request-Id.
   * @param envelope envelope del evento recibido
   * @param eventId eventId ya parseado, o null si falta o no es UUID
   * @param correlation headers de correlación recibidos
   * @return el motivo del rechazo, o null si cumple el contrato */
  private static Rejected rejection(JsonNode envelope, UUID eventId, Correlation correlation) {
    if (eventId == null) {
      return new Rejected(
          AttemptClosedRejection.INVALID_EVENT_ID,
          hasText(envelope.get("event_id"))
              ? "event_id no es un UUID válido"
              : "Evento sin event_id");
    }
    if (!hasValidEventVersion(envelope)) {
      return new Rejected(
          AttemptClosedRejection.INVALID_EVENT_VERSION, "event_version ausente o distinto de 1");
    }
    if (!hasValidTimestamp(envelope)) {
      return new Rejected(
          AttemptClosedRejection.INVALID_TIMESTAMP, "timestamp ausente o no es texto ISO-8601 UTC");
    }
    if (!PRODUCER.matcher(envelope.path("producer").asText("")).matches()) {
      return new Rejected(
          AttemptClosedRejection.INVALID_PRODUCER,
          "producer ausente o no sigue tema-XX-service-name");
    }
    if (!TraceContext.isValidTraceparent(correlation.traceparent())) {
      return new Rejected(
          AttemptClosedRejection.INVALID_TRACEPARENT,
          "header traceparent ausente o no es un W3C Trace Context válido");
    }
    if (!TraceContext.isValidRequestId(correlation.requestId())) {
      return new Rejected(
          AttemptClosedRejection.INVALID_REQUEST_ID,
          "header X-Request-Id ausente, vacío o de más de "
              + TraceContext.MAX_REQUEST_ID_LENGTH
              + " caracteres, o con caracteres de control o separadores de línea");
    }
    return null;
  }

  /** @param envelope envelope del evento recibido
   * @return el eventId, o null si falta o no es un UUID */
  private static UUID eventId(JsonNode envelope) {
    JsonNode node = envelope.get("event_id");
    if (!hasText(node)) {
      return null;
    }
    try {
      return UUID.fromString(node.asText());
    } catch (IllegalArgumentException notUuid) {
      return null;
    }
  }

  private static boolean hasText(JsonNode node) {
    return node != null && !node.isNull() && !node.asText().isBlank();
  }

  /** @param envelope envelope del evento recibido
   * @return true si {@code timestamp} es texto ISO-8601 en UTC ({@code ...Z});
   * un número (Instant serializado por defecto) no se acepta */
  private static boolean hasValidTimestamp(JsonNode envelope) {
    JsonNode timestamp = envelope.path("timestamp");
    if (!timestamp.isTextual() || !timestamp.asText().endsWith("Z")) {
      return false;
    }
    try {
      return Instant.parse(timestamp.asText()) != null;
    } catch (DateTimeParseException notIso) {
      return false;
    }
  }

  /** @param header valor de un header Kafka tal como lo entrega el mapper
   * @return el valor como texto UTF-8, o null */
  private static String text(Object header) {
    if (header instanceof byte[] bytes) {
      return new String(bytes, StandardCharsets.UTF_8);
    }
    return header == null ? null : header.toString();
  }

  /** @param envelope envelope del evento recibido
   * @return true si {@code eventVersion} es el entero JSON vigente (1) */
  private static boolean hasValidEventVersion(JsonNode envelope) {
    JsonNode version = envelope.path("event_version");
    return version.isIntegralNumber() && version.asLong() == EventEnvelope.CURRENT_VERSION;
  }

  /** @param payload nodo {@code payload} del evento {@code ATTEMPT_CLOSED}
   * @return el intento cerrado, o null */
  private static ClosedAttempt closedAttempt(JsonNode payload) {
    try {
      JsonNode transcript = payload.path("transcript");
      if (!transcript.isArray()) {
        return null;
      }
      return new ClosedAttempt(
          uuid(payload, "attempt_id"),
          uuid(payload, "course_cohort_id"),
          uuid(payload, "learner_id"),
          uuidOrNull(payload, "challenge_id"),
          transcript);
    } catch (IllegalArgumentException notUuid) {
      return null;
    }
  }

  private static UUID uuid(JsonNode payload, String field) {
    return UUID.fromString(payload.path(field).asText(""));
  }

  /** @param payload nodo payload del evento
   * @param field nombre del campo a leer
   * @return el UUID del campo, o null si el campo falta o no es un UUID válido */
  private static UUID uuidOrNull(JsonNode payload, String field) {
    String text = payload.path(field).asText(null);
    if (text == null || text.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(text);
    } catch (IllegalArgumentException notUuid) {
      LOG.warn("{} no es un UUID válido en el evento [valor={}]", field, text);
      return null;
    }
  }

  /** Correlación recibida en los headers del evento.
   * @param traceparent header W3C {@code traceparent}
   * @param requestId header {@code X-Request-Id} */
  private record Correlation(String traceparent, String requestId) { }

  /** Motivo de un rechazo del envelope o de sus headers.
   * @param code código estable que viaja en ATTEMPT_CLOSED_REJECTED
   * @param deadLetterReason texto que se guarda en event_dead_letter */
  private record Rejected(AttemptClosedRejection code, String deadLetterReason) { }
}
