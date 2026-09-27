package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class PracticeAttemptClosedListenerTest {
  private final UUID eventId = UUID.randomUUID();
  private final UUID attemptId = UUID.randomUUID();
  private final UUID cohortId = UUID.randomUUID();
  private final UUID learnerId = UUID.randomUUID();

  private final KafkaConsumedEventsRepository consumed = mock(KafkaConsumedEventsRepository.class);
  private final DeadLetterPublisher deadLetter = mock(DeadLetterPublisher.class);
  private final AttemptEvaluationService evaluation = mock(AttemptEvaluationService.class);
  private final PracticeAttemptClosedListener listener =
      new PracticeAttemptClosedListener(consumed, deadLetter, evaluation, new ObjectMapper());

  @Test
  void aClosedAttemptIsEvaluatedOnceWithTheFieldsOfTheContract() {
    when(consumed.tryReserve(
            eq(eventId),
            eq(KafkaTopics.LLM_EVENTS),
            eq("ATTEMPT_CLOSED"),
            eq(PracticeAttemptClosedListener.CONSUMER_GROUP)))
        .thenReturn(true);

    listener.onMessage(attemptClosed("ATTEMPT_CLOSED", validPayload()), "key");

    var attempt = ArgumentCaptor.forClass(ClosedAttempt.class);
    verify(evaluation).evaluate(attempt.capture());
    assertThat(attempt.getValue().attemptId()).isEqualTo(attemptId);
    assertThat(attempt.getValue().courseCohortId()).isEqualTo(cohortId);
    assertThat(attempt.getValue().learnerId()).isEqualTo(learnerId);
    assertThat(attempt.getValue().transcript()).hasSize(1);
    verify(deadLetter, never()).send(anyString(), any(), anyString(), anyString());
  }

  @Test
  void aDuplicatedEventIsNotEvaluatedAgain() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(false);

    listener.onMessage(attemptClosed("ATTEMPT_CLOSED", validPayload()), "key");

    verify(evaluation, never()).evaluate(any());
  }

  @Test
  void otherEventTypesOnTheSameTopicAreIgnoredWithoutReservingOrDeadLettering() {
    listener.onMessage(attemptClosed("SCORE_CALCULATED", "{}"), "key");
    listener.onMessage("{\"eventType\":\"MESSAGE_UNBLOCKED\"}", "key");

    verify(consumed, never()).tryReserve(any(), anyString(), anyString(), anyString());
    verify(evaluation, never()).evaluate(any());
    verify(deadLetter, never()).send(anyString(), any(), anyString(), anyString());
  }

  @Test
  void anAttemptClosedWithoutTheContractFieldsGoesToDeadLetterInsteadOfBeingEvaluated() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);

    listener.onMessage(attemptClosed("ATTEMPT_CLOSED", "{}"), "key");

    verify(evaluation, never()).evaluate(any());
    verify(deadLetter).send(eq(KafkaTopics.LLM_EVENTS), eq("key"), anyString(), anyString());
  }

  @Test
  void aPayloadWithANonUuidIdOrANonArrayTranscriptGoesToDeadLetter() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);

    listener.onMessage(
        attemptClosed("ATTEMPT_CLOSED", validPayload().replace(attemptId.toString(), "no-es-uuid")),
        "key");
    listener.onMessage(
        attemptClosed(
            "ATTEMPT_CLOSED", validPayload().replace("[{\"role\":\"student\"}]", "\"texto\"")),
        "key");

    verify(evaluation, never()).evaluate(any());
    verify(deadLetter, org.mockito.Mockito.times(2))
        .send(eq(KafkaTopics.LLM_EVENTS), eq("key"), anyString(), anyString());
  }

  @Test
  void malformedEventsStillGoToDeadLetterBeforeReservingAnything() {
    listener.onMessage("no es json {", "key");
    listener.onMessage("{\"noEventId\":true}", "key");

    verify(deadLetter, org.mockito.Mockito.times(2))
        .send(eq(KafkaTopics.LLM_EVENTS), eq("key"), anyString(), anyString());
    verify(consumed, never()).tryReserve(any(), anyString(), anyString(), anyString());
    verify(evaluation, never()).evaluate(any());
  }

  @Test
  void anEventWithoutEventVersionOneGoesToDeadLetterBeforeReservingAnything() {
    listener.onMessage(withVersion(null), "key");
    listener.onMessage(withVersion("\"1\""), "key");
    listener.onMessage(withVersion("0"), "key");
    listener.onMessage(withVersion("2"), "key");
    listener.onMessage(withVersion("1.5"), "key");

    verify(deadLetter, org.mockito.Mockito.times(5))
        .send(
            eq(KafkaTopics.LLM_EVENTS),
            eq("key"),
            anyString(),
            eq("eventVersion ausente o distinto de 1"));
    verify(consumed, never()).tryReserve(any(), anyString(), anyString(), anyString());
    verify(evaluation, never()).evaluate(any());
  }

  private String attemptClosed(String eventType, String payload) {
    return envelope(eventType, "1", payload);
  }

  private String withVersion(String eventVersion) {
    return envelope("ATTEMPT_CLOSED", eventVersion, validPayload());
  }

  private String envelope(String eventType, String eventVersion, String payload) {
    String version = eventVersion == null ? "" : "\"eventVersion\":" + eventVersion + ",";
    return "{\"eventId\":\""
        + eventId
        + "\",\"eventType\":\""
        + eventType
        + "\","
        + version
        + "\"producer\":\"practice-service\",\"payload\":"
        + payload
        + "}";
  }

  private String validPayload() {
    return "{\"attemptId\":\""
        + attemptId
        + "\",\"courseCohortId\":\""
        + cohortId
        + "\",\"learnerId\":\""
        + learnerId
        + "\",\"transcript\":[{\"role\":\"student\"}]}";
  }
}
