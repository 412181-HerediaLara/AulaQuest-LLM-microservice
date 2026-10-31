package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.ApplyRequiredResourceEventUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceTestSupport.InMemoryDeduplication;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceTestSupport.InMemoryRegistry;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RequiredResourceEventConsumerTest {
  private static final String TOPIC = "courses-required-resources";
  private static final UUID CHALLENGE = UUID.randomUUID();
  private static final UUID COHORT = UUID.randomUUID();
  /** Sin header organization_id: la comprobación de transporte no aplica. */
  private static final Map<String, Object> NO_HEADERS = Map.of();
  private static final String TRACE = "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01";
  private final ObjectMapper mapper = new ObjectMapper();
  private final DeadLetterPublisher deadLetter = mock(DeadLetterPublisher.class);
  private InMemoryRegistry registry;
  private InMemoryDeduplication deduplication;
  private final EventCourseOwnership ownership = mock(EventCourseOwnership.class);
  private RequiredResourceEventConsumer consumer;

  @BeforeEach
  void setUp() {
    registry = new InMemoryRegistry();
    deduplication = new InMemoryDeduplication();
    var apply = new ApplyRequiredResourceEventUseCase(registry, deduplication);
    var properties = new RequiredResourceKafkaConfiguration.Properties(TOPIC, null);
    consumer = new RequiredResourceEventConsumer(
        apply, deadLetter, mapper, properties, ownership, new OrganizationScopeContext("on"));
    org.mockito.Mockito.when(ownership.claim(org.mockito.ArgumentMatchers.any(),
        org.mockito.ArgumentMatchers.any())).thenReturn(TestOrganization.ID);
  }

  @Test
  void appliesValidEventOnce() {
    String body = envelope(UUID.randomUUID(), "REQUIRED_RESOURCE_CHANGED", 1, true);

    consumer.onMessage(body, "key", "req-1", TRACE, NO_HEADERS);

    assertThat(registry.resources).hasSize(1);
    assertThat(deduplication.reserved).hasSize(1);
    verify(deadLetter, never()).send(anyString(), anyString(), anyString(), anyString());
  }

  @Test
  void anEventWithoutOrganizationIsDeadLetteredAndNotApplied() {
    org.mockito.Mockito.doThrow(new EventCourseOwnership.MissingOrganizationException("none"))
        .when(ownership).claim(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    String body = envelope(UUID.randomUUID(), "REQUIRED_RESOURCE_CHANGED", 1, true);

    consumer.onMessage(body, "key", "req-1", TRACE, NO_HEADERS);

    assertThat(registry.resources).isEmpty();
    verify(deadLetter).send(anyString(), anyString(), anyString(), anyString());
  }

  @Test
  void aCoursesOutageIsRetriedAndNotDeadLettered() {
    org.mockito.Mockito.doThrow(new EventCourseOwnership.OwnershipUnavailableException("none"))
        .when(ownership).claim(org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any());
    String body = envelope(UUID.randomUUID(), "REQUIRED_RESOURCE_CHANGED", 1, true);

    assertThatThrownBy(() -> consumer.onMessage(body, "key", "req-1", TRACE, NO_HEADERS))
        .isInstanceOf(EventCourseOwnership.OwnershipUnavailableException.class);

    assertThat(registry.resources).isEmpty();
    verify(deadLetter, never()).send(anyString(), anyString(), anyString(), anyString());
  }

  @Test
  void ignoresDuplicateEvent() {
    UUID eventId = UUID.randomUUID();
    String body = envelope(eventId, "REQUIRED_RESOURCE_CHANGED", 1, true);

    consumer.onMessage(body, "key", "req-1", TRACE, NO_HEADERS);
    consumer.onMessage(body, "key", "req-1", TRACE, NO_HEADERS);

    assertThat(registry.resources).hasSize(1);
    assertThat(deduplication.reserved).hasSize(1);
    verify(deadLetter, never()).send(anyString(), anyString(), anyString(), anyString());
  }

  @Test
  void ignoresOutOfOrderEvent() {
    consumer.onMessage(
        envelope(UUID.randomUUID(), "REQUIRED_RESOURCE_CHANGED", 2, true), "key", "req", TRACE, NO_HEADERS);
    consumer.onMessage(
        envelope(UUID.randomUUID(), "REQUIRED_RESOURCE_CHANGED", 1, false), "key", "req", TRACE, NO_HEADERS);

    assertThat(registry.resources.values().iterator().next().sourceVersion()).isEqualTo(2);
    assertThat(registry.resources.values().iterator().next().sourceActive()).isTrue();
  }

  @Test
  void sendsVersionConflictToDeadLetter() {
    consumer.onMessage(
        envelope(UUID.randomUUID(), "REQUIRED_RESOURCE_CHANGED", 1, true), "key", "req", TRACE, NO_HEADERS);

    String conflicting = envelope(UUID.randomUUID(), "REQUIRED_RESOURCE_CHANGED", 1, false);
    consumer.onMessage(conflicting, "key", "req", TRACE, NO_HEADERS);

    verify(deadLetter).send(
        eq(TOPIC), eq("key"), eq(conflicting), eq("REQUIRED_RESOURCE_VERSION_CONFLICT"));
  }

  @Test
  void sendsMissingEventTypeToDeadLetter() {
    String body = envelope(UUID.randomUUID(), null, 1, true);

    consumer.onMessage(body, "key", "req", TRACE, NO_HEADERS);

    verify(deadLetter).send(eq(TOPIC), eq("key"), eq(body), eq("REQUIRED_RESOURCE_PAYLOAD_INVALID"));
  }

  @Test
  void sendsMissingTraceparentToDeadLetter() {
    String body = envelope(UUID.randomUUID(), "REQUIRED_RESOURCE_CHANGED", 1, true);

    consumer.onMessage(body, "key", "req", null, NO_HEADERS);

    verify(deadLetter).send(anyString(), anyString(), anyString(), anyString());
  }

  @Test
  void sendsMalformedEnvelopeToDeadLetter() {
    consumer.onMessage("not-json", "key", "req", TRACE, NO_HEADERS);

    verify(deadLetter).send(anyString(), anyString(), anyString(), anyString());
  }

  @Test
  void contradictoryOrganizationIsDeadLetteredBeforeClaimingOrApplying() {
    String body = withOrganization(envelope(UUID.randomUUID(), "REQUIRED_RESOURCE_CHANGED", 1, true),
        TestOrganization.ID);

    consumer.onMessage(body, "key", "req-1", TRACE,
        Map.of(EventEnvelope.ORGANIZATION_FIELD, UUID.randomUUID().toString()));

    verify(deadLetter).send(eq(TOPIC), eq("key"), eq(body), contains("organization_id"));
    verify(ownership, never()).claim(any(), any());
    assertThat(registry.resources).isEmpty();
    assertThat(deduplication.reserved).isEmpty();
  }

  @Test
  void matchingOrganizationTransportIsApplied() {
    String body = withOrganization(envelope(UUID.randomUUID(), "REQUIRED_RESOURCE_CHANGED", 1, true),
        TestOrganization.ID);

    consumer.onMessage(body, "key", "req-1", TRACE,
        Map.of(EventEnvelope.ORGANIZATION_FIELD, TestOrganization.ID.toString()));

    assertThat(registry.resources).hasSize(1);
    verify(deadLetter, never()).send(anyString(), anyString(), anyString(), anyString());
  }

  @Test
  void refusesToSubscribeWithoutConfiguredTopic() {
    var apply = new ApplyRequiredResourceEventUseCase(registry, deduplication);
    var blank = new RequiredResourceKafkaConfiguration.Properties(" ", null);

    assertThatThrownBy(() -> new RequiredResourceEventConsumer(
            apply, deadLetter, mapper, blank, ownership, new OrganizationScopeContext("on")))
        .isInstanceOf(IllegalStateException.class);
  }

  private String withOrganization(String body, UUID organization) {
    ObjectNode node = (ObjectNode) read(body);
    node.put(EventEnvelope.ORGANIZATION_FIELD, organization.toString());
    return node.toString();
  }

  private com.fasterxml.jackson.databind.JsonNode read(String body) {
    try {
      return mapper.readTree(body);
    } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
      throw new IllegalStateException(invalid);
    }
  }

  private String envelope(UUID eventId, String eventType, long sourceVersion, boolean active) {
    ObjectNode node = mapper.createObjectNode();
    node.put("event_id", eventId.toString());
    if (eventType != null) {
      node.put("event_type", eventType);
    }
    ObjectNode payload = node.putObject("payload");
    payload.put("resourceType", "CHALLENGE");
    payload.put("resourceId", CHALLENGE.toString());
    payload.put("courseCohortId", COHORT.toString());
    payload.put("sourceActive", active);
    payload.put("requiresCalibration", true);
    payload.put("sourceVersion", sourceVersion);
    return node.toString();
  }
}
