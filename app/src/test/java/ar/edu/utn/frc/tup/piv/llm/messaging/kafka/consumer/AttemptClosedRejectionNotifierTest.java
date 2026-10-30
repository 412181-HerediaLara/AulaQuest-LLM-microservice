package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.AttemptClosedRejectionNotifier.RejectedMessage;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AttemptClosedRejectionNotifierTest {
  private static final String SECRET = "texto-secreto-del-alumno";

  private final DeadLetterPublisher deadLetter = mock(DeadLetterPublisher.class);
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final CourseOrganizationRegistry courseOrganizations =
      mock(CourseOrganizationRegistry.class);
  private final OrganizationScopeContext organizationScope =
      new OrganizationScopeContext("on");
  private final AttemptClosedRejectionNotifier notifier =
      new AttemptClosedRejectionNotifier(
          deadLetter, events, courseOrganizations, organizationScope);
  private final ObjectMapper mapper = new ObjectMapper();
  private final UUID attemptId = UUID.randomUUID();
  private final UUID cohortId = UUID.randomUUID();
  private final UUID eventId = UUID.randomUUID();
  private final UUID ownerOrganizationId = TestOrganization.ID;

  @BeforeEach
  void setUp() {
    when(courseOrganizations.find(cohortId)).thenReturn(Optional.of(ownerOrganizationId));
  }

  @Test
  void theWirePayloadIsSnakeCaseWithExplicitNullsAndWithoutTheTranscript() throws Exception {
    JsonNode envelope =
        mapper.readTree(
            "{\"event_id\":\"" + eventId + "\",\"payload\":{\"attempt_id\":\"" + attemptId
                + "\",\"transcript\":[{\"content\":\"" + SECRET + "\"}]}}");

    notifier.reject(
        new RejectedMessage("k", envelope.toString(), envelope),
        AttemptClosedRejection.INVALID_PAYLOAD,
        "motivo");

    ObjectMapper wire =
        EventOutboxRepository.snakeCasePayloadMapper(
            new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_NULL));
    JsonNode json = wire.valueToTree(captured(attemptId.toString()));
    assertThat(json.path("attempt_id").asText()).isEqualTo(attemptId.toString());
    assertThat(json.has("course_cohort_id")).isTrue();
    assertThat(json.get("course_cohort_id").isNull()).isTrue();
    assertThat(json.path("original_event_id").asText()).isEqualTo(eventId.toString());
    assertThat(json.path("reason_code").asText()).isEqualTo("INVALID_PAYLOAD");
    assertThat(json.path("reason").asText())
        .isEqualTo(AttemptClosedRejection.INVALID_PAYLOAD.reason());
    assertThat(json.toString()).doesNotContain(SECRET);
    assertThat(json.has("transcript")).isFalse();
    assertThat(json.size()).isEqualTo(5);
    verify(deadLetter).sendRedacted(KafkaTopics.LLM_EVENTS, "k", envelope.toString(), "motivo");
  }

  @Test
  void withoutAttemptTheKeyIsTheOriginalEventId() throws Exception {
    JsonNode envelope =
        mapper.readTree(
            "{\"event_id\":\"" + eventId + "\",\"payload\":{\"course_cohort_id\":\"" + cohortId
                + "\"}}");

    notifier.reject(
        new RejectedMessage(null, envelope.toString(), envelope),
        AttemptClosedRejection.INVALID_PAYLOAD,
        "motivo");

    AttemptClosedRejected rejected = captured(eventId.toString());
    assertThat(rejected.attemptId()).isNull();
    assertThat(rejected.courseCohortId()).isEqualTo(cohortId);
  }

  @Test
  void aRejectedEventForAnUnregisteredCourseWithMultiOrgOnIsSkipped() throws Exception {
    UUID unownedCohortId = UUID.randomUUID();
    when(courseOrganizations.find(unownedCohortId)).thenReturn(Optional.empty());
    JsonNode envelope =
        mapper.readTree(
            "{\"event_id\":\"" + eventId + "\",\"payload\":{\"attempt_id\":\"" + attemptId
                + "\",\"course_cohort_id\":\"" + unownedCohortId + "\"}}");

    notifier.reject(
        new RejectedMessage("k", envelope.toString(), envelope),
        AttemptClosedRejection.INVALID_PAYLOAD,
        "missing organization");

    verify(deadLetter)
        .sendRedacted(KafkaTopics.LLM_EVENTS, "k", envelope.toString(), "missing organization");
    verify(events, never()).enqueueForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void aRejectedEventForAnUnregisteredCourseWithMultiOrgOffIsAnnounced() throws Exception {
    UUID unownedCohortId = UUID.randomUUID();
    when(courseOrganizations.find(unownedCohortId)).thenReturn(Optional.empty());
    organizationScope.setMultiOrgMode("off");
    JsonNode envelope =
        mapper.readTree(
            "{\"event_id\":\"" + eventId + "\",\"payload\":{\"attempt_id\":\"" + attemptId
                + "\",\"course_cohort_id\":\"" + unownedCohortId + "\"}}");

    notifier.reject(
        new RejectedMessage("k", envelope.toString(), envelope),
        AttemptClosedRejection.INVALID_PAYLOAD,
        "unregistered with multi-org off");

    verify(deadLetter)
        .sendRedacted(
            KafkaTopics.LLM_EVENTS, "k", envelope.toString(), "unregistered with multi-org off");
    verify(events)
        .enqueueForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(attemptId.toString()),
            eq(AttemptClosedRejectionNotifier.ATTEMPT_CLOSED_REJECTED),
            any(),
            eq(unownedCohortId));
  }

  @Test
  void idsThatAreNotUuidTextAreLeftNullAndTheKeyIsANewUuid() throws Exception {
    JsonNode envelope =
        mapper.readTree(
            "{\"event_id\":123,\"payload\":{\"attempt_id\":\"no-uuid\",\"course_cohort_id\":{}}}");

    notifier.reject(
        new RejectedMessage("k", envelope.toString(), envelope),
        AttemptClosedRejection.INVALID_EVENT_ID,
        "motivo");

    AttemptClosedRejected rejected = capturedWithAnyKey();
    assertThat(rejected.attemptId()).isNull();
    assertThat(rejected.courseCohortId()).isNull();
    assertThat(rejected.originalEventId()).isNull();
  }

  @Test
  void aJsonThatIsNotAnObjectIsAnnouncedWithoutIds() throws Exception {
    JsonNode envelope = mapper.readTree("[1,2]");

    notifier.reject(
        new RejectedMessage("k", "[1,2]", envelope),
        AttemptClosedRejection.INVALID_EVENT_ID,
        "Evento sin event_id");

    assertThat(capturedWithAnyKey().attemptId()).isNull();
  }

  @Test
  void withoutAReadableCohortTheRejectionIsAnnouncedEvenWithMultiOrgOn() throws Exception {
    JsonNode envelope =
        mapper.readTree(
            "{\"event_id\":\"" + eventId + "\",\"payload\":{\"attempt_id\":\"" + attemptId
                + "\",\"course_cohort_id\":\"no-es-uuid\"}}");

    notifier.reject(
        new RejectedMessage("k", envelope.toString(), envelope),
        AttemptClosedRejection.INVALID_PAYLOAD,
        "motivo");

    verify(events)
        .enqueueForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(attemptId.toString()),
            eq(AttemptClosedRejectionNotifier.ATTEMPT_CLOSED_REJECTED),
            any(),
            eq(null));
    verify(courseOrganizations, never()).find(any());
  }

  private AttemptClosedRejected captured(String expectedKey) {
    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events)
        .enqueueForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(expectedKey),
            eq(AttemptClosedRejectionNotifier.ATTEMPT_CLOSED_REJECTED),
            payload.capture(), any());
    return (AttemptClosedRejected) payload.getValue();
  }

  private AttemptClosedRejected capturedWithAnyKey() {
    var key = ArgumentCaptor.forClass(String.class);
    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events)
        .enqueueForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            key.capture(),
            eq(AttemptClosedRejectionNotifier.ATTEMPT_CLOSED_REJECTED),
            payload.capture(), any());
    assertThat(UUID.fromString(key.getValue())).isNotNull();
    return (AttemptClosedRejected) payload.getValue();
  }
}
