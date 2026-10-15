package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class DeadLetterPublisherTest {

  private static final String TOPIC = "evaluation-events";
  private static final String KEY = "cohort-key";
  private static final String RAW_VALUE = "{\"eventId\":\"2f1c\",\"eventType\":\"INCIDENT\"}";
  private static final String REASON = "INCIDENT_PAYLOAD_INVALID";

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final DeadLetterPublisher publisher = new DeadLetterPublisher(jdbc);

  @Test
  void sendPersistsTheRawValueOfTheRejectedMessage() {
    publisher.send(TOPIC, KEY, RAW_VALUE, REASON);

    verify(jdbc).update(anyString(), eq(TOPIC), eq(KEY), eq(RAW_VALUE), eq(REASON));
  }

  @Test
  void deadLetterWithRawValuePersistsItSoTheEventStaysReplayable() {
    publisher.deadLetter(TOPIC, KEY, REASON, RAW_VALUE);

    verify(jdbc).update(anyString(), eq(TOPIC), eq(KEY), eq(RAW_VALUE), eq(REASON));
  }

  @Test
  void deadLetterWithoutRawValueRemainsBackwardCompatibleAndPersistsNull() {
    publisher.deadLetter(TOPIC, KEY, REASON);

    verify(jdbc).update(anyString(), eq(TOPIC), eq(KEY), isNull(), eq(REASON));
  }
}
