package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.ApplyRequiredResourceEventUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.ApplyRequiredResourceEventUseCase.ApplyOutcome;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResourceEventData;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Validates and applies Courses required-resource events transactionally using
 * the single durable reservation owned by the apply use case.
 * <p>The listener only starts when Kafka is enabled AND the real Courses topic
 * is configured. The topic is deliberately not defaulted: its value is not
 * confirmed, so an unconfigured environment skips the listener instead of
 * subscribing to an invented topic. */
@Component
@ConditionalOnExpression(
    "${llm.kafka.enabled:false} && '${llm.kafka.required-resources.topic:}'.length() > 0")
public class RequiredResourceEventConsumer {
  /** Short RFC 7807 code for an invalid envelope. */
  private static final String PAYLOAD_INVALID = "REQUIRED_RESOURCE_PAYLOAD_INVALID";
  /** Short reason stored when a divergent version reaches the consumer. */
  private static final String VERSION_CONFLICT = "REQUIRED_RESOURCE_VERSION_CONFLICT";
  /** Minimum accepted source version. */
  private static final long MIN_SOURCE_VERSION = 1L;
  /** Source topic validated at startup; never an invented default. */
  private final String topic;
  /** Use case that reserves once and applies the effect. */
  private final ApplyRequiredResourceEventUseCase apply;
  /** Persists invalid messages for later inspection. */
  private final DeadLetterPublisher deadLetter;
  /** Parses event envelopes. */
  private final ObjectMapper mapper;
  /** Registers the organization that owns the event's course. */
  private final EventCourseOwnership ownership;
  /** Scope installed while the event is applied. */
  private final OrganizationScopeContext organizationScope;

  /** @param applyParam event use case
   * @param deadLetterParam dead-letter writer
   * @param mapperParam JSON mapper
   * @param propertiesParam required-resource kafka binding
   * @param ownershipParam course owner check
   * @param organizationScopeParam event scope to install */
  public RequiredResourceEventConsumer(
      ApplyRequiredResourceEventUseCase applyParam,
      DeadLetterPublisher deadLetterParam,
      ObjectMapper mapperParam,
      RequiredResourceKafkaConfiguration.Properties propertiesParam,
      EventCourseOwnership ownershipParam,
      OrganizationScopeContext organizationScopeParam) {
    if (propertiesParam.topic() == null || propertiesParam.topic().isBlank()) {
      throw new IllegalStateException(
          "llm.kafka.required-resources.topic es obligatorio cuando llm.kafka.enabled=true;"
              + " el topic real de Cursos todavía no está confirmado");
    }
    this.topic = propertiesParam.topic();
    this.apply = applyParam;
    this.deadLetter = deadLetterParam;
    this.mapper = mapperParam;
    this.ownership = ownershipParam;
    this.organizationScope = organizationScopeParam;
  }

  /** Validates and applies one event, dead-lettering malformed or conflicting
   * input without looping.
   * @param rawValue envelope JSON
   * @param key partition key
   * @param requestId request identifier
   * @param traceparent trace context */
  @Transactional
  public void onMessage(
      String rawValue, String key, String requestId, String traceparent) {
    onMessage(rawValue, key, requestId, traceparent, java.util.Map.of());
  }

  /** Consumes the transport headers as well as the existing event contract.
   * @param rawValue event JSON
   * @param key partition key
   * @param requestId request correlation
   * @param traceparent trace correlation
   * @param headers transport headers */
  @KafkaListener(
      topics = "${llm.kafka.required-resources.topic}",
      groupId = "${llm.kafka.required-resources.consumer-group:llm-required-resources}")
  @Transactional
  public void onMessage(
      @Payload String rawValue,
      @Header(value = "kafka_receivedMessageKey", required = false) String key,
      @Header(value = "X-Request-Id", required = false) String requestId,
      @Header(value = "traceparent", required = false) String traceparent,
      @org.springframework.messaging.handler.annotation.Headers java.util.Map<String, Object> headers) {
    Parsed parsed;
    UUID organizationId;
    try {
      JsonNode envelope = mapper.readTree(rawValue);
      String organizationRejection = EnvelopeValidation.organizationRejection(envelope, headers.get("organization_id"));
      if (organizationRejection != null) {
        deadLetter.send(topic, key, rawValue, organizationRejection);
        return;
      }
      parsed = parse(envelope, requestId, traceparent);
      organizationId = ownership.claim(envelope, parsed.event().courseCohortId());
    } catch (EventCourseOwnership.MissingOrganizationException
        | com.fasterxml.jackson.core.JsonProcessingException
        | IllegalArgumentException invalid) {
      deadLetter.send(topic, key, rawValue, reasonOf(invalid));
      return;
    }
    try (var ignored = organizationScope.bindOrganization(organizationId)) {
      ApplyOutcome outcome = apply.execute(parsed.event(), parsed.eventType(), requestId, traceparent);
      if (outcome == ApplyOutcome.VERSION_CONFLICT) {
        deadLetter.send(topic, key, rawValue, VERSION_CONFLICT);
      }
    }
  }

  private static Parsed parse(JsonNode envelope, String requestId, String traceparent) {
    if (envelope == null || envelope.isMissingNode() || requestId == null || requestId.isBlank()
        || traceparent == null || traceparent.isBlank()) {
      throw new IllegalArgumentException(PAYLOAD_INVALID);
    }
    UUID eventId = UUID.fromString(envelope.path("event_id").asText());
    String eventType = envelope.path("event_type").asText(null);
    if (eventType == null || eventType.isBlank()) {
      throw new IllegalArgumentException(PAYLOAD_INVALID);
    }
    JsonNode payload = envelope.path("payload");
    long sourceVersion = payload.path("sourceVersion").asLong();
    if (sourceVersion < MIN_SOURCE_VERSION) {
      throw new IllegalArgumentException(PAYLOAD_INVALID);
    }
    RequiredResourceEvent event = new RequiredResourceEvent(
        RequiredResource.ResourceType.valueOf(payload.path("resourceType").asText()),
        UUID.fromString(payload.path("resourceId").asText()),
        UUID.fromString(payload.path("courseCohortId").asText()),
        payload.path("sourceActive").asBoolean(),
        payload.path("requiresCalibration").asBoolean(),
        sourceVersion);
    return new Parsed(eventType, new RequiredResourceEventData(
        event.resourceType(), event.resourceId(), event.courseCohortId(), event.sourceActive(),
        event.requiresCalibration(), event.sourceVersion(), eventId));
  }

  private static String reasonOf(Throwable invalid) {
    String message = invalid.getMessage();
    return message == null || message.isBlank() ? "invalid event" : message;
  }

  private record Parsed(String eventType, RequiredResourceEventData event) { }
}
