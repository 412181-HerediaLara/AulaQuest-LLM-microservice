package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventEnvelopeJsonTest {

  private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

  @Test
  void theOrganizationTravelsAsSnakeCaseOrganizationIdAndReadsBack() throws Exception {
    UUID organizationId = UUID.randomUUID();
    var envelope =
        new EventEnvelope(
            UUID.randomUUID(), "MATERIAL_INDEXING_FAILED", OffsetDateTime.parse("2026-10-25T08:00:00Z"),
            "tema-07-llm-service", Map.of("version", 1), organizationId);

    String json = mapper.writeValueAsString(envelope);
    EventEnvelope read = mapper.readValue(json, EventEnvelope.class);

    assertThat(mapper.readTree(json).get(EventEnvelope.ORGANIZATION_FIELD).asText())
        .isEqualTo(organizationId.toString());
    assertThat(json).doesNotContain("organizationId");
    assertThat(read.organizationId()).isEqualTo(organizationId);
    assertThat(read.payload()).isEqualTo(Map.of("version", 1));
  }

  @Test
  void aPlatformEventOmitsTheOrganization() throws Exception {
    var envelope =
        new EventEnvelope(
            UUID.randomUUID(), "EVALUATOR_RECOVERED", OffsetDateTime.parse("2026-10-25T08:00:00Z"),
            "tema-07-llm-service", Map.of());

    String json = mapper.writeValueAsString(envelope);

    assertThat(envelope.organizationId()).isNull();
    assertThat(mapper.readTree(json).has(EventEnvelope.ORGANIZATION_FIELD)).isFalse();
    assertThat(mapper.readValue(json, EventEnvelope.class).organizationId()).isNull();
  }
}
