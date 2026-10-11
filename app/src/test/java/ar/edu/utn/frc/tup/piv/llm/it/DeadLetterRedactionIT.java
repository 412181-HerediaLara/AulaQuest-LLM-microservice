package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.DeadLetterPublisher;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** US #4993 (tarea #5007): un aviso rechazado del evaluador no deja la transcripción en la base. */
class DeadLetterRedactionIT extends AbstractIntegrationIT {
  private static final String SECRET = "ana.perez@alumno.edu.ar no entiende su recursión";

  @Autowired private DeadLetterPublisher deadLetter;

  private final UUID attemptId = UUID.randomUUID();
  private final UUID cohortId = UUID.randomUUID();

  private String attemptClosed() {
    return "{\"eventId\":\"" + UUID.randomUUID() + "\",\"eventType\":\"ATTEMPT_CLOSED\",\"payload\":{"
        + "\"attemptId\":\"" + attemptId + "\",\"courseCohortId\":\"" + cohortId + "\","
        + "\"learnerId\":\"" + UUID.randomUUID() + "\","
        + "\"transcript\":[{\"role\":\"student\",\"content\":\"" + SECRET + "\"}]}}";
  }

  private Map<String, Object> row(String key) {
    return jdbc.queryForMap(
        "select source_topic, message_key, raw_value, payload::text as payload, reason,"
            + " payload ->> 'attemptId' as attempt, payload ->> 'courseCohortId' as cohort"
            + " from llm.event_dead_letter where message_key = ?",
        key);
  }

  @Test
  void aRedactedEventStoresNoContentInAnyColumn() {
    String key = attemptId.toString();

    deadLetter.sendRedacted(KafkaTopics.LLM_EVENTS, key, attemptClosed(), "Evento sin eventId");

    Map<String, Object> row = row(key);
    assertThat(row.get("raw_value")).isNull();
    assertThat(row.get("attempt")).isEqualTo(attemptId.toString());
    assertThat(row.get("cohort")).isEqualTo(cohortId.toString());
    assertThat(row.values())
        .allSatisfy(value -> assertThat(String.valueOf(value)).doesNotContain("ana.perez", "recursión"));
  }

  @Test
  void aFreeTextKeyIsDiscardedWhileTheAttemptMetadataIsPreserved() {
    deadLetter.sendRedacted(KafkaTopics.LLM_EVENTS, SECRET, attemptClosed(), "JSON malformado");

    Map<String, Object> row = jdbc.queryForMap(
        "select message_key, raw_value, payload::text as payload from llm.event_dead_letter"
            + " where payload ->> 'attemptId' = ?", attemptId.toString());
    assertThat(row.get("message_key")).isNull();
    assertThat(row.get("raw_value")).isNull();
    assertThat(String.valueOf(row.get("payload"))).contains(attemptId.toString(), cohortId.toString())
        .doesNotContain(SECRET);
  }

  /** Los otros escritores de la tabla (material de cursos y RAG) no cambian: siguen con send. */
  @Test
  void theUnredactedWriteUsedByOtherConsumersIsUnchanged() {
    String key = "plain-" + UUID.randomUUID();

    deadLetter.send(KafkaTopics.COURSES_EVENTS, key, "{\"material\":true}", "JSON malformado");

    Map<String, Object> row = row(key);
    assertThat(row.get("raw_value")).isEqualTo("{\"material\":true}");
    assertThat(row.get("payload")).isNull();
  }
}
