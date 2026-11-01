package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationReversalService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Headers;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Consumidor idempotente de {@code chat.events} (Tema 11) que solo atiende
 * {@code MODERATION_DECISION_REVERSED} (contrato de moderación §5.3): un docente
 * o ADMIN revirtió en chat un bloqueo nuestro. Lo cuenta como falso positivo y
 * nunca cambia la decisión. Valida envelope y headers, deduplica por
 * {@code event_id} y manda lo inválido a {@code event_dead_letter} sin bloquear
 * la partición. El resto de los eventos de chat se ignora. */
@Component
@ConditionalOnProperty(prefix = "llm.kafka", name = "enabled", havingValue = "true")
public class ModerationReversalListener {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationReversalListener.class);
  /** Grupo consumidor propio (contratos-kafka v2 §9). */
  static final String CONSUMER_GROUP = "tema-07-llm-service-group";
  /** Único evento de chat que nos interesa. */
  static final String REVERSED = "MODERATION_DECISION_REVERSED";
  /** Único productor autorizado a revertir (contrato §5.3): evita que otro
   * servicio del bus infle la métrica de falsos positivos. */
  static final String CHAT_PRODUCER = "tema-11-chat";

  /** Cuenta la reversión como falso positivo. */
  private final ModerationReversalService reversals;
  /** Deduplicación del lado consumidor. */
  private final KafkaConsumedEventsRepository consumedEvents;
  /** Destino de los eventos mal formados o inválidos. */
  private final DeadLetterPublisher deadLetterPublisher;
  /** Usado para parsear el envelope del evento recibido. */
  private final ObjectMapper mapper;

  /** @param reversalsParam registro de falsos positivos
   * @param consumedEventsParam repositorio de deduplicación
   * @param deadLetterPublisherParam destino de eventos inválidos
   * @param mapperParam parser del envelope */
  public ModerationReversalListener(
      ModerationReversalService reversalsParam,
      KafkaConsumedEventsRepository consumedEventsParam,
      DeadLetterPublisher deadLetterPublisherParam,
      ObjectMapper mapperParam) {
    this.reversals = reversalsParam;
    this.consumedEvents = consumedEventsParam;
    this.deadLetterPublisher = deadLetterPublisherParam;
    this.mapper = mapperParam;
  }

  /** @param rawValue cuerpo crudo del mensaje Kafka (el envelope serializado)
   * @param key clave del mensaje Kafka (message_id)
   * @param headers headers del mensaje, con traceparent y X-Request-Id */
  @KafkaListener(topics = KafkaTopics.CHAT_EVENTS, groupId = CONSUMER_GROUP)
  @Transactional
  public void onMessage(
      @Payload String rawValue,
      @Header(value = "kafka_receivedMessageKey", required = false) String key,
      @Headers Map<String, Object> headers) {
    JsonNode envelope;
    try {
      envelope = mapper.readTree(rawValue);
    } catch (Exception malformed) {
      // chat.events mezcla eventos de varios productores: un cuerpo ilegible no
      // se puede atribuir a nosotros, así que se ignora sin dead-letter.
      LOG.warn("Mensaje ilegible en chat.events ignorado [key={}]",
          ar.edu.utn.frc.tup.piv.llm.moderation.application.LogSafe.value(key));
      return;
    }

    if (envelope == null || !envelope.isObject()) {
      LOG.warn("Non-object message in chat.events ignored");
      return;
    }
    String eventType = envelope.path("event_type").asText(null);
    if (!REVERSED.equals(eventType)) {
      LOG.debug("Evento de chat.events ignorado [eventType={}]", eventType);
      return;
    }

    UUID eventId = EnvelopeValidation.eventId(envelope);
    String requestId = EnvelopeValidation.textHeader(headers.get(IdentityHeaders.REQUEST_ID));
    String organizationRejection = EnvelopeValidation.organizationRejection(envelope, headers.get(EventEnvelope.ORGANIZATION_FIELD));
    if (organizationRejection != null) {
      deadLetter(key, rawValue, organizationRejection);
      return;
    }
    String rejection =
        EnvelopeValidation.rejection(
            envelope,
            eventId,
            EnvelopeValidation.textHeader(headers.get(IdentityHeaders.TRACEPARENT)),
            requestId);
    if (rejection != null) {
      deadLetter(key, rawValue, rejection);
      return;
    }
    if (!CHAT_PRODUCER.equals(envelope.path("producer").asText(null))) {
      deadLetter(key, rawValue, REVERSED + " de un productor distinto de " + CHAT_PRODUCER);
      return;
    }

    JsonNode payload = envelope.path("payload");
    UUID decisionId = uuid(payload, "decision_id");
    if (!hasText(payload, "message_id") || decisionId == null || !isIsoZ(payload, "reversed_at")) {
      deadLetter(
          key,
          rawValue,
          REVERSED + " sin message_id, decision_id o reversed_at válidos");
      return;
    }

    if (!consumedEvents.tryReserve(eventId, KafkaTopics.CHAT_EVENTS, eventType, CONSUMER_GROUP)) {
      LOG.info("Evento duplicado ignorado [eventId={}, eventType={}]", eventId, eventType);
      return;
    }
    ModerationReversalService.Outcome outcome = reversals.record(payload.path("message_id").asText(), decisionId);
    if (outcome == ModerationReversalService.Outcome.MESSAGE_MISMATCH) {
      deadLetter(key, rawValue, "Decision does not belong to message");
      return;
    }
    LOG.info(
        "Reversión de chat procesada [eventId={}, requestId={}, decision_id={}, resultado={}]",
        eventId,
        requestId,
        decisionId,
        outcome);
  }

  private void deadLetter(String key, String rawValue, String reason) {
    deadLetterPublisher.send(KafkaTopics.CHAT_EVENTS, key, rawValue, reason);
  }

  private static boolean hasText(JsonNode payload, String field) {
    return EnvelopeValidation.hasText(payload.get(field));
  }

  private static UUID uuid(JsonNode payload, String field) {
    if (!hasText(payload, field)) {
      return null;
    }
    try {
      return UUID.fromString(payload.get(field).asText());
    } catch (IllegalArgumentException notUuid) {
      return null;
    }
  }

  private static boolean isIsoZ(JsonNode payload, String field) {
    if (!hasText(payload, field)) {
      return false;
    }
    String value = payload.get(field).asText();
    if (!value.endsWith("Z")) {
      return false;
    }
    try {
      return Instant.parse(value) != null;
    } catch (DateTimeParseException notIso) {
      return false;
    }
  }
}
