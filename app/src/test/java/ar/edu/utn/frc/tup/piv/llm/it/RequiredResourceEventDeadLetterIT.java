package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RequiredResourceRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.ApplyRequiredResourceEventUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceDeduplicationPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.DeadLetterPublisher;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.EventCourseOwnership;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.RequiredResourceEventConsumer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.RequiredResourceKafkaConfiguration;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Integration of the required-resource dead-letter route: the real consumer
 * writes malformed and version-conflicting events through the real {@link
 * DeadLetterPublisher} into the append-only {@code llm.event_dead_letter} table,
 * proving persisted (not mocked) dead-letter behaviour. */
class RequiredResourceEventDeadLetterIT extends AbstractIntegrationIT {
  private static final String TOPIC = "it-required-resources";
  /** Sin header organization_id: la comprobación de transporte no aplica. */
  private static final java.util.Map<String, Object> NO_HEADERS = java.util.Map.of();
  private static final String TRACE =
      "00-cccccccccccccccccccccccccccccccc-dddddddddddddddd-01";

  @Autowired
  private RequiredResourceRegistryPort registry;
  @Autowired
  private RequiredResourceDeduplicationPort deduplication;
  @Autowired
  private DeadLetterPublisher deadLetter;

  private RequiredResourceEventConsumer consumer;

  /** The real Courses topic is not confirmed; bind a placeholder value so the
   * deduplication ledger and dead-letter source topic are deterministic. */
  @DynamicPropertySource
  static void requiredResourceTopic(DynamicPropertyRegistry registry) {
    registry.add("llm.kafka.required-resources.topic", () -> TOPIC);
  }

  @BeforeEach
  void setUp() {
    jdbc.update("delete from llm.calibration_required_resource_activity");
    jdbc.update("delete from llm.calibration_required_resource_sync_batches");
    jdbc.update("delete from llm.calibration_required_resources");
    var apply = new ApplyRequiredResourceEventUseCase(registry, deduplication);
    var properties = new RequiredResourceKafkaConfiguration.Properties(TOPIC, null);
    EventCourseOwnership ownership = org.mockito.Mockito.mock(EventCourseOwnership.class);
    org.mockito.Mockito.when(ownership.claim(org.mockito.ArgumentMatchers.any(),
        org.mockito.ArgumentMatchers.any())).thenReturn(UUID.randomUUID());
    consumer = new RequiredResourceEventConsumer(
        apply, deadLetter, json, properties, ownership, new OrganizationScopeContext("on"));
  }

  @Test
  void malformedEnvelopeIsPersistedInDeadLetter() {
    String marker = "malformed-" + UUID.randomUUID();
    String raw = "{\"event_id\":\"" + UUID.randomUUID() + "\",\"marker\":\"" + marker
        + "\",\"payload\":{\"sourceVersion\":1}}";

    consumer.onMessage(raw, marker, "req-" + marker, TRACE, NO_HEADERS);

    assertThat(deadLetterRows(raw, "REQUIRED_RESOURCE_PAYLOAD_INVALID")).isEqualTo(1);
  }

  @Test
  void versionConflictIsPersistedInDeadLetter() {
    UUID challenge = UUID.randomUUID();
    UUID cohort = UUID.randomUUID();

    String first = envelope(UUID.randomUUID(), 1, true, challenge, cohort);
    consumer.onMessage(first, "key-1", "req-1", TRACE, NO_HEADERS);
    assertThat(registry.find(RequiredResource.ResourceType.CHALLENGE, challenge, cohort)).isPresent();

    String conflict = envelope(UUID.randomUUID(), 1, false, challenge, cohort);
    consumer.onMessage(conflict, "key-1", "req-1", TRACE, NO_HEADERS);

    assertThat(deadLetterRows(conflict, "REQUIRED_RESOURCE_VERSION_CONFLICT")).isEqualTo(1);
    assertThat(
            registry
                .find(RequiredResource.ResourceType.CHALLENGE, challenge, cohort)
                .orElseThrow()
                .sourceActive())
        .as("a version conflict must not overwrite the persisted projection")
        .isTrue();
  }

  @Test
  void missingCorrelationHeaderIsPersistedInDeadLetter() {
    UUID challenge = UUID.randomUUID();
    UUID cohort = UUID.randomUUID();
    String raw = envelope(UUID.randomUUID(), 1, true, challenge, cohort);

    consumer.onMessage(raw, "key-" + challenge, "req", null, NO_HEADERS);

    assertThat(deadLetterRows(raw, "REQUIRED_RESOURCE_PAYLOAD_INVALID")).isEqualTo(1);
  }

  private int deadLetterRows(String rawValue, String reason) {
    Integer rows = jdbc.queryForObject(
        "select count(*) from llm.event_dead_letter where source_topic=? and raw_value=?"
            + " and reason=?",
        Integer.class,
        TOPIC,
        rawValue,
        reason);
    return rows == null ? 0 : rows;
  }

  private String envelope(
      UUID eventId, long sourceVersion, boolean active, UUID challenge, UUID cohort) {
    ObjectNode node = json.createObjectNode();
    node.put("event_id", eventId.toString());
    node.put("event_type", "REQUIRED_RESOURCE_CHANGED");
    ObjectNode payload = node.putObject("payload");
    payload.put("resourceType", "CHALLENGE");
    payload.put("resourceId", challenge.toString());
    payload.put("courseCohortId", cohort.toString());
    payload.put("sourceActive", active);
    payload.put("requiresCalibration", true);
    payload.put("sourceVersion", sourceVersion);
    return node.toString();
  }
}
