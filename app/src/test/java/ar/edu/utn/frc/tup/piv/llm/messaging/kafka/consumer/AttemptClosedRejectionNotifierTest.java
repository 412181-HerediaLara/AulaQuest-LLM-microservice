package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.AttemptClosedRejectionNotifier.RejectedMessage;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AttemptClosedRejectionNotifierTest {
  private static final String SECRET = "texto-secreto-del-alumno";

  private final DeadLetterPublisher deadLetter = mock(DeadLetterPublisher.class);
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final AttemptClosedRejectionNotifier notifier =
      new AttemptClosedRejectionNotifier(deadLetter, events);
  private final ObjectMapper mapper = new ObjectMapper();
  private final UUID attemptId = UUID.randomUUID();
  private final UUID cohortId = UUID.randomUUID();
  private final UUID eventId = UUID.randomUUID();
  private final UUID ownerOrganizationId = TestOrganization.ID;

  @Test
  void theWirePayloadIsSnakeCaseAndWithoutTheTranscript() throws Exception {
    JsonNode envelope =
        mapper.readTree(
            "{\"event_id\":\"" + eventId + "\",\"organization_id\":\""
                + ownerOrganizationId + "\",\"payload\":{\"attempt_id\":\"" + attemptId
                + "\",\"course_cohort_id\":\"" + cohortId
                + "\",\"transcript\":[{\"content\":\"" + SECRET + "\"}]}}");

    notifier.reject(
        new RejectedMessage("k", envelope.toString(), envelope),
        AttemptClosedRejection.INVALID_PAYLOAD,
        "motivo",
        ownerOrganizationId);

    ObjectMapper wire =
        EventOutboxRepository.snakeCasePayloadMapper(
            new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_NULL));
    JsonNode json = wire.valueToTree(captured(attemptId.toString()));
    assertThat(json.path("attempt_id").asText()).isEqualTo(attemptId.toString());
    assertThat(json.path("course_cohort_id").asText()).isEqualTo(cohortId.toString());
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
            "{\"event_id\":\"" + eventId + "\",\"organization_id\":\""
                + ownerOrganizationId + "\",\"payload\":{\"course_cohort_id\":\"" + cohortId
                + "\"}}");

    notifier.reject(
        new RejectedMessage(null, envelope.toString(), envelope),
        AttemptClosedRejection.INVALID_PAYLOAD,
        "motivo",
        ownerOrganizationId);

    AttemptClosedRejected rejected = captured(eventId.toString());
    assertThat(rejected.attemptId()).isNull();
    assertThat(rejected.courseCohortId()).isEqualTo(cohortId);
  }

  @Test
  void aRejectedEventWithoutOrganizationIsDeadLetteredWithoutAnOutboxNotification()
      throws Exception {
    JsonNode envelope =
        mapper.readTree(
            "{\"event_id\":\"" + eventId + "\",\"payload\":{\"attempt_id\":\"" + attemptId
                + "\",\"course_cohort_id\":\"" + cohortId + "\"}}");

    notifier.reject(
        new RejectedMessage("k", envelope.toString(), envelope),
        AttemptClosedRejection.INVALID_PAYLOAD,
        "missing organization");

    verify(deadLetter)
        .sendRedacted(KafkaTopics.LLM_EVENTS, "k", envelope.toString(), "missing organization");
    verify(events, org.mockito.Mockito.never())
        .enqueueForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void idsThatAreNotUuidTextAreDeadLetteredWithoutAnOutboxNotification() throws Exception {
    JsonNode envelope =
        mapper.readTree(
            "{\"event_id\":123,\"payload\":{\"attempt_id\":\"no-uuid\",\"course_cohort_id\":{}}}");

    notifier.reject(
        new RejectedMessage("k", envelope.toString(), envelope),
        AttemptClosedRejection.INVALID_EVENT_ID,
        "motivo");

    verify(events, org.mockito.Mockito.never())
        .enqueueForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void aJsonThatIsNotAnObjectIsDeadLetteredWithoutAnOutboxNotification() throws Exception {
    JsonNode envelope = mapper.readTree("[1,2]");

    notifier.reject(
        new RejectedMessage("k", "[1,2]", envelope),
        AttemptClosedRejection.INVALID_EVENT_ID,
        "Evento sin event_id");

    verify(events, org.mockito.Mockito.never())
        .enqueueForCourse(any(), any(), any(), any(), any());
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

}
