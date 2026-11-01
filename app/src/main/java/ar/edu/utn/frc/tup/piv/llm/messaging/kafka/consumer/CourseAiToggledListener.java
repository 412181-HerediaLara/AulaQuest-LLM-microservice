package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiEnabledCacheEvictionPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

/** Invalida el estado de IA cacheado al recibir un cambio de Cursos. */
@Component
@ConditionalOnProperty(prefix = "llm.kafka", name = "enabled", havingValue = "true")
public class CourseAiToggledListener {
  /** Grupo independiente del consumidor de materiales. */
  static final String CONSUMER_GROUP = "tema-07-llm-service-ai-cache-group";
  /** Flag de arranque del consumidor. */
  static final String ENABLED_PROPERTY = "${llm.courses.ai-enabled-events.enabled:false}";
  /** Tipo de evento de cambio de modo de IA. */
  static final String AI_TOGGLED = "COURSE_COHORT_AI_TOGGLED";
  /** Logger del consumidor. */
  private static final Logger LOG = LoggerFactory.getLogger(CourseAiToggledListener.class);
  /** Puerto de invalidación de caché. */
  private final CourseAiEnabledCacheEvictionPort cache;
  /** Destino de eventos inválidos. */
  private final DeadLetterPublisher deadLetters;
  /** Parser del envelope. */
  private final ObjectMapper mapper;

  /** @param cacheParam puerto de invalidación
   * @param deadLettersParam destino de eventos inválidos
   * @param mapperParam parser del envelope */
  public CourseAiToggledListener(CourseAiEnabledCacheEvictionPort cacheParam,
      DeadLetterPublisher deadLettersParam, ObjectMapper mapperParam) {
    this.cache = cacheParam;
    this.deadLetters = deadLettersParam;
    this.mapper = mapperParam;
  }

  /** @param rawValueParam cuerpo del evento
   * @param keyParam clave Kafka opcional
   * @param headersParam headers de correlación y organización */
  @KafkaListener(topics = KafkaTopics.COURSES_EVENTS, groupId = CONSUMER_GROUP,
      autoStartup = ENABLED_PROPERTY, properties = "auto.offset.reset=latest")
  public void onMessage(@Payload String rawValueParam,
      @Header(value = "kafka_receivedMessageKey", required = false) String keyParam,
      @Headers Map<String, Object> headersParam) {
    JsonNode envelope;
    try {
      envelope = mapper.readTree(rawValueParam);
    } catch (Exception malformed) {
      LOG.debug("Evento courses.events con JSON malformado ignorado");
      return;
    }
    if (envelope == null || !AI_TOGGLED.equals(envelope.path("event_type").asText(null))) {
      LOG.debug("Evento courses.events de otro tipo ignorado");
      return;
    }
    UUID eventId = EnvelopeValidation.eventId(envelope);
    String traceparent = EnvelopeValidation.textHeader(headersParam.get(IdentityHeaders.TRACEPARENT));
    String requestId = EnvelopeValidation.textHeader(headersParam.get(IdentityHeaders.REQUEST_ID));
    EnvelopeValidation.Rejection rejection =
        EnvelopeValidation.rejectionReason(envelope, eventId, traceparent, requestId);
    if (rejection != null) {
      deadLetters.send(KafkaTopics.COURSES_EVENTS, keyParam, rawValueParam,
          EnvelopeValidation.rejectionMessage(envelope, rejection));
      return;
    }
    String organizationRejection = EnvelopeValidation.organizationRejection(
        envelope, headersParam.get(EventEnvelope.ORGANIZATION_FIELD));
    if (organizationRejection != null) {
      deadLetters.send(KafkaTopics.COURSES_EVENTS, keyParam, rawValueParam, organizationRejection);
      return;
    }
    UUID cohortId;
    try {
      JsonNode cohort = envelope.path("payload").path("course_cohort_id");
      cohortId = UUID.fromString(cohort.isTextual() ? cohort.asText() : "");
    } catch (IllegalArgumentException invalid) {
      deadLetters.send(KafkaTopics.COURSES_EVENTS, keyParam, rawValueParam,
          "course_cohort_id ausente o no es un UUID válido");
      return;
    }
    cache.evict(cohortId);
    LOG.info("Caché invalidada [course_cohort_id={}, event_id={}, traceparent={}, X-Request-Id={}]",
        cohortId, eventId, traceparent, requestId);
  }
}
