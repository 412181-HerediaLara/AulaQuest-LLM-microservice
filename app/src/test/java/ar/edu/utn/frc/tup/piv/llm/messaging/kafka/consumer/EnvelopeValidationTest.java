package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Validación del envelope y de los headers de correlación (EP-09, T01). */
class EnvelopeValidationTest {
  private static final String TRACEPARENT =
      "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void organizationTransportIsRejectedOnlyWhenHeaderAndEnvelopeDisagree() {
    UUID organization = UUID.randomUUID();
    var tenant = mapper.createObjectNode().put(EventEnvelope.ORGANIZATION_FIELD, organization.toString());
    assertThat(EnvelopeValidation.organizationRejection(tenant, organization.toString())).isNull();
    assertThat(EnvelopeValidation.organizationRejection(tenant, " " + organization + " ")).isNull();
    assertThat(EnvelopeValidation.organizationRejection(tenant,
        organization.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8))).isNull();
    assertThat(EnvelopeValidation.organizationRejection(tenant, UUID.randomUUID().toString()))
        .isEqualTo("organization_id contradictorio entre header y envelope");
    assertThat(EnvelopeValidation.organizationRejection(tenant, "invalid")).isNotNull();
    assertThat(EnvelopeValidation.organizationRejection(tenant, new Object())).isNotNull();
    assertThat(EnvelopeValidation.organizationRejection(
        mapper.createObjectNode().put(EventEnvelope.ORGANIZATION_FIELD, 1), organization.toString()))
        .isNotNull();
    assertThat(EnvelopeValidation.organizationRejection(
        mapper.createObjectNode().put(EventEnvelope.ORGANIZATION_FIELD, "bad"), organization.toString()))
        .isNotNull();
  }

  @Test
  void organizationOnOneSideOnlyIsNotAContradiction() {
    UUID organization = UUID.randomUUID();
    var tenant = mapper.createObjectNode().put(EventEnvelope.ORGANIZATION_FIELD, organization.toString());
    assertThat(EnvelopeValidation.organizationRejection(tenant, null)).isNull();
    assertThat(EnvelopeValidation.organizationRejection(tenant, " ")).isNull();
    assertThat(EnvelopeValidation.organizationRejection(mapper.createObjectNode(), null)).isNull();
    assertThat(EnvelopeValidation.organizationRejection(null, organization.toString())).isNull();
    assertThat(EnvelopeValidation.organizationRejection(mapper.createObjectNode(), organization.toString()))
        .isNull();
    assertThat(EnvelopeValidation.organizationRejection(
        mapper.createObjectNode().putNull(EventEnvelope.ORGANIZATION_FIELD), organization.toString()))
        .isNull();
    assertThat(EnvelopeValidation.organizationRejection(
        mapper.createObjectNode().put(EventEnvelope.ORGANIZATION_FIELD, "bad"), null)).isNull();
  }

  private JsonNode envelope(String eventId, String eventVersion, String timestamp, String producer)
      throws Exception {
    return mapper.readTree(
        "{\"event_id\":\""
            + eventId
            + "\",\"event_type\":\"X\",\"event_version\":"
            + eventVersion
            + ",\"timestamp\":\""
            + timestamp
            + "\",\"producer\":\""
            + producer
            + "\",\"payload\":{}}");
  }

  private JsonNode wellFormed(String eventId, String eventVersion, String timestamp, String producer)
      throws Exception {
    return envelope(eventId, eventVersion, timestamp, producer);
  }

  private String reject(JsonNode node, String traceparent, String requestId) {
    return EnvelopeValidation.rejection(
        node, EnvelopeValidation.eventId(node), traceparent, requestId);
  }

  private EnvelopeValidation.Rejection reason(JsonNode node, String traceparent, String requestId) {
    return EnvelopeValidation.rejectionReason(
        node, EnvelopeValidation.eventId(node), traceparent, requestId);
  }

  @Test
  void acceptsAWellFormedEnvelope() throws Exception {
    JsonNode node =
        wellFormed(
            UUID.randomUUID().toString(), "1", "2026-09-30T11:00:00Z", "tema-02-courses-service");

    assertThat(reject(node, TRACEPARENT, "req-1")).isNull();
    assertThat(reason(node, TRACEPARENT, "req-1")).isNull();
  }

  @Test
  void classifiesEveryInvalidFieldWithAClosedReasonAndMessage() throws Exception {
    JsonNode badId = wellFormed("not-a-uuid", "1", "2026-09-30T11:00:00Z", "tema-02-courses-service");
    assertThat(reason(badId, TRACEPARENT, "req-1"))
        .isEqualTo(EnvelopeValidation.Rejection.EVENT_ID);
    assertThat(reject(badId, TRACEPARENT, "req-1")).isEqualTo("event_id no es un UUID válido");

    JsonNode noId = wellFormed("", "1", "2026-09-30T11:00:00Z", "tema-02-courses-service");
    assertThat(EnvelopeValidation.rejectionMessage(noId, EnvelopeValidation.Rejection.EVENT_ID))
        .isEqualTo("Evento sin event_id");

    JsonNode badVersion =
        wellFormed(UUID.randomUUID().toString(), "2", "2026-09-30T11:00:00Z", "tema-02-courses-service");
    assertThat(reason(badVersion, TRACEPARENT, "req-1"))
        .isEqualTo(EnvelopeValidation.Rejection.EVENT_VERSION);
    assertThat(reject(badVersion, TRACEPARENT, "req-1"))
        .isEqualTo("event_version ausente o distinto de 1");

    JsonNode badTimestamp =
        wellFormed(UUID.randomUUID().toString(), "1", "no-iso", "tema-02-courses-service");
    assertThat(reason(badTimestamp, TRACEPARENT, "req-1"))
        .isEqualTo(EnvelopeValidation.Rejection.TIMESTAMP);
    assertThat(reject(badTimestamp, TRACEPARENT, "req-1"))
        .isEqualTo("timestamp ausente o no es texto ISO-8601 UTC");

    JsonNode badProducer =
        wellFormed(UUID.randomUUID().toString(), "1", "2026-09-30T11:00:00Z", "courses");
    assertThat(reason(badProducer, TRACEPARENT, "req-1"))
        .isEqualTo(EnvelopeValidation.Rejection.PRODUCER);
    assertThat(reject(badProducer, TRACEPARENT, "req-1"))
        .isEqualTo("producer ausente o no sigue tema-XX-service-name");

    JsonNode ok =
        wellFormed(UUID.randomUUID().toString(), "1", "2026-09-30T11:00:00Z", "tema-02-courses-service");
    assertThat(reason(ok, "no-soy-traceparent", "req-1"))
        .isEqualTo(EnvelopeValidation.Rejection.TRACEPARENT);
    assertThat(reject(ok, "no-soy-traceparent", "req-1"))
        .isEqualTo("header traceparent ausente o no es un W3C Trace Context válido");

    assertThat(reason(ok, TRACEPARENT, "req\n1"))
        .isEqualTo(EnvelopeValidation.Rejection.REQUEST_ID);
    assertThat(reject(ok, TRACEPARENT, "req\n1")).startsWith("header X-Request-Id");
  }

  @Test
  void readsHeadersAndRejectsAMissingEventId() {
    assertThat(EnvelopeValidation.textHeader("req-1")).isEqualTo("req-1");
    assertThat(EnvelopeValidation.textHeader("req-1".getBytes())).isEqualTo("req-1");
    assertThat(EnvelopeValidation.textHeader(null)).isNull();
    assertThat(EnvelopeValidation.eventId(mapper.createObjectNode())).isNull();
  }
}
