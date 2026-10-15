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

/** Pruebas del consumidor D-133: desactivado por defecto es no-op y no
 * confirma offsets (preserva el hecho para D-133); activado valida el envelope,
 * manda lo inválido a dead-letter y no despacha aviso al alumno mientras no
 * exista la confirmación de aplicación de economía. */
class ScoreResolvedNotificationListenerTest {

  private final UUID eventId = UUID.randomUUID();
  private final UUID cohortId = UUID.randomUUID();
  private final UUID attemptId = UUID.randomUUID();
  private final UUID learnerId = UUID.randomUUID();

  private final DeadLetterPublisher deadLetter = mock(DeadLetterPublisher.class);
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void disabledConsumerIsANoOpForEveryMessageAndDoesNotConfirmOffsets() {
    ScoreResolvedNotificationListener listener =
        new ScoreResolvedNotificationListener(false, deadLetter, mapper);

    assertThatCode(() -> listener.onMessage("{ roto", "key")).doesNotThrowAnyException();
    assertThatCode(() -> listener.onMessage(scoreCalculated("DEFERRED"), "key"))
        .doesNotThrowAnyException();
    assertThatCode(() -> listener.onMessage(scoreCalculated(null), "key"))
        .doesNotThrowAnyException();

    verifyNoInteractions(deadLetter);
  }

  @Test
  void aDeferredScoreResolvedDoesNotNotifyWithoutTheEconomyConfirmation() {
    enabledListener().onMessage(scoreCalculated("DEFERRED"), "key");

    verifyNoInteractions(deadLetter);
  }

  @Test
  void aPlainScoreCalculatedIsConsumedWithoutNotifyOrDeadLetter() {
    enabledListener().onMessage(scoreCalculated(null), "key");

    verifyNoInteractions(deadLetter);
  }

  @Test
  void aMalformedJsonGoesToDeadLetterWithRawContent() {
    enabledListener().onMessage("no json {", "key");

    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq("key"),
            eq(ScoreResolvedNotificationListener.EVENT_JSON_INVALID),
            eq("no json {"));
  }

  @Test
  void anEnvelopeWithoutEventIdGoesToDeadLetterWithRawContent() {
    String rawValue = "{\"event_type\":\"SCORE_CALCULATED\",\"payload\":{}}";
    enabledListener().onMessage(rawValue, "key");

    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq("key"),
            eq(ScoreResolvedNotificationListener.EVENT_ID_INVALID),
            eq(rawValue));
  }

  @Test
  void anotherEventTypeIsIgnored() {
    enabledListener()
        .onMessage(
            "{\"event_id\":\"" + eventId + "\",\"event_type\":\"SCORE_DEFERRED\",\"payload\":{}}",
            "key");

    verify(deadLetter, never()).deadLetter(anyString(), any(), anyString(), anyString());
  }

  private ScoreResolvedNotificationListener enabledListener() {
    return new ScoreResolvedNotificationListener(true, deadLetter, mapper);
  }

  private String scoreCalculated(String resolutionOrigin) {
    String origin = resolutionOrigin == null ? "null" : "\"" + resolutionOrigin + "\"";
    return "{\"event_id\":\""
        + eventId
        + "\",\"event_type\":\"SCORE_CALCULATED\",\"producer\":\"llm-service\",\"payload\":{"
        + "\"attempt_id\":\""
        + attemptId
        + "\",\"course_cohort_id\":\""
        + cohortId
        + "\",\"learner_id\":\""
        + learnerId
        + "\",\"score\":80,\"resolution_origin\":"
        + origin
        + "}}";
  }
}
