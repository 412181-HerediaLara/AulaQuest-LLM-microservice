package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

/**
 * Consumer STUB inactivo por diseño (D-133): el aviso al alumno (LEARNER)
 * exige un hecho de confirmación de economía que aún no existe. Se activa
 * solo con llm.notifications.score-applied-confirmation.enabled=true y el
 * contrato AsyncAPI aprobado; el flag por sí solo no notifica a nadie.
 */
@Component
@ConditionalOnProperty(prefix = "llm", name = {"kafka.enabled", "notifications.enabled"},
    havingValue = "true")
public class ScoreModifierAppliedListener {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ScoreModifierAppliedListener.class);
  /** Grupo consumidor propio dentro del tópico compartido. */
  static final String CONSUMER_GROUP = "llm-service-score-modifier-applied";
  /** Tipo de evento futuro que confirmará la aplicación del modificador. */
  static final String SCORE_MODIFIER_APPLIED = "SCORE_MODIFIER_APPLIED";
  /** Motivo ciego con el que se descarta un mensaje que no es JSON. */
  static final String EVENT_JSON_INVALID = "EVENT_JSON_INVALID";
  /** Motivo ciego con el que se descarta un envelope sin {@code eventId} UUID. */
  static final String EVENT_ID_INVALID = "EVENT_ID_INVALID";
  /** Flag de activación compartido por {@code @Value} y {@code autoStartup}. */
  static final String ENABLED_PROPERTY =
      "${llm.notifications.score-applied-confirmation.enabled:false}";

  /** Indica si el consumer está habilitado; en {@code false} es no-op. */
  private final boolean enabled;
  /** Destino blindado de eventos mal formados o fuera de contrato. */
  private final DeadLetterPublisher deadLetterPublisher;
  /** Parser del envelope del evento recibido. */
  private final ObjectMapper mapper;

  /** @param enabledParam flag de activación (por defecto apagado)
   * @param deadLetterPublisherParam destino de eventos inválidos
   * @param mapperParam parser del envelope del evento */
  public ScoreModifierAppliedListener(
      @Value(ENABLED_PROPERTY) boolean enabledParam,
      DeadLetterPublisher deadLetterPublisherParam,
      ObjectMapper mapperParam) {
    this.enabled = enabledParam;
    this.deadLetterPublisher = deadLetterPublisherParam;
    this.mapper = mapperParam;
  }

  /** Observa el hecho futuro sin notificar al alumno; desactivado es no-op.
   * Activado valida el envelope y registra la confirmación a la espera del
   * contrato ratificado. Un JSON o envelope inválido va a dead-letter ciego.
   * @param rawValue cuerpo crudo del mensaje Kafka (el envelope serializado)
   * @param key clave del mensaje Kafka, si viene informada */
  @KafkaListener(topics = KafkaTopics.LLM_EVENTS, groupId = CONSUMER_GROUP,
      containerFactory = "f5NotificationKafkaListenerContainerFactory",
      autoStartup = ENABLED_PROPERTY, properties = "auto.offset.reset=latest")
  public void onMessage(
      @Payload String rawValue,
      @Header(value = "kafka_receivedMessageKey", required = false) String key) {
    if (!enabled) {
      LOG.debug("Consumer de modificador aplicado inactivo por diseño; mensaje ignorado");
      return;
    }
    JsonNode envelope;
    try {
      envelope = mapper.readTree(rawValue);
    } catch (Exception malformed) {
      deadLetter(key, EVENT_JSON_INVALID, rawValue);
      return;
    }
    String eventType = envelope.path("event_type").asText(null);
    if (!SCORE_MODIFIER_APPLIED.equals(eventType)) {
      return;
    }

    UUID eventId = uuid(envelope.get("event_id"));
    if (eventId == null) {
      deadLetter(key, EVENT_ID_INVALID, rawValue);
      return;
    }
    if (!SCORE_MODIFIER_APPLIED.equals(eventType)) {
      LOG.debug(
          "Evento ignorado por el consumer de modificador aplicado [eventId={}, eventType={}]",
          eventId,
          eventType);
      return;
    }
    LOG.info(
        "Confirmación de modificador aplicado observada; el despacho al alumno espera el contrato"
            + " ratificado [eventId={}]",
        eventId);
  }

  /** @param key clave del mensaje Kafka, si viene informada
   * @param reason motivo ciego del descarte
   * @param rawValue cuerpo crudo del mensaje consumido; permite
   *     reprocesar el descarte */
  private void deadLetter(String key, String reason, String rawValue) {
    deadLetterPublisher.deadLetter(KafkaTopics.LLM_EVENTS, key, reason, rawValue);
  }

  /** @param node nodo con un UUID textual, puede faltar o venir nulo
   * @return el UUID, o {@code null} si el campo falta o no es un UUID */
  private static UUID uuid(JsonNode node) {
    if (node == null) {
      return null;
    }
    String value = node.asText("");
    if (value.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException notUuid) {
      return null;
    }
  }
}
