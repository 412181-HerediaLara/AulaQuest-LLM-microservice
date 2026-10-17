package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ScoreModifierAppliedListenerTest {

  private final DeadLetterPublisher deadLetter = mock(DeadLetterPublisher.class);
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void disabledConsumerIsANoOpForEveryMessage() {
    ScoreModifierAppliedListener listener =
        new ScoreModifierAppliedListener(false, deadLetter, mapper);

    assertThatCode(() -> listener.onMessage("{ roto", "key")).doesNotThrowAnyException();
    assertThatCode(() -> listener.onMessage(futureConfirmation(), "key"))
        .doesNotThrowAnyException();

    verifyNoInteractions(deadLetter);
  }

  @Test
  void enabledConsumerDeadLettersMalformedJson() {
    ScoreModifierAppliedListener listener =
        new ScoreModifierAppliedListener(true, deadLetter, mapper);

    listener.onMessage("{ roto", "key");

    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq("key"),
            eq(ScoreModifierAppliedListener.EVENT_JSON_INVALID),
            eq("{ roto"));
  }

  @Test
  void enabledConsumerDeadLettersEnvelopeWithoutEventId() {
    ScoreModifierAppliedListener listener =
        new ScoreModifierAppliedListener(true, deadLetter, mapper);

    String envelope = "{\"event_type\":\"SCORE_MODIFIER_APPLIED\",\"payload\":{}}";
    listener.onMessage(envelope, "key");

    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq("key"),
            eq(ScoreModifierAppliedListener.EVENT_ID_INVALID),
            eq(envelope));
  }

  @Test
  void enabledConsumerIgnoresAnotherEventType() {
    ScoreModifierAppliedListener listener =
        new ScoreModifierAppliedListener(true, deadLetter, mapper);

    listener.onMessage(
        "{\"event_id\":\""
            + UUID.randomUUID()
            + "\",\"event_type\":\"SCORE_CALCULATED\",\"payload\":{}}",
        "key");

    verify(deadLetter, never()).deadLetter(anyString(), any(), anyString(), anyString());
  }

  @Test
  void enabledConsumerObservesTheFutureConfirmationWithoutNotifying() {
    ScoreModifierAppliedListener listener =
        new ScoreModifierAppliedListener(true, deadLetter, mapper);

    assertThatCode(() -> listener.onMessage(futureConfirmation(), "key"))
        .doesNotThrowAnyException();

    verify(deadLetter, never()).deadLetter(anyString(), any(), anyString(), anyString());
  }

  private String futureConfirmation() {
    return "{\"event_id\":\""
        + UUID.randomUUID()
        + "\",\"event_type\":\"SCORE_MODIFIER_APPLIED\",\"producer\":\"economy-service\","
        + "\"payload\":{}}";
  }
}
