package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** La retención del outbox contra Postgres real: el resultado sin nota no se purga, porque es la
 * única marca de que un intento ya cerró sin nota y el contrato lo promete una sola vez. */
class EventOutboxRetentionIT extends AbstractIntegrationIT {

  private static final int RETENTION_DAYS = 30;

  @Autowired private EventOutboxRepository outbox;

  @Test
  void theRetainedTypeIsTheSameOneTheEvaluatorPublishes() {
    assertThat(EventOutboxRepository.RETAINED_EVENT_TYPE)
        .isEqualTo(AttemptEvaluationService.SCORE_NOT_EVALUATED);
  }

  @Test
  void theNotEvaluatedResultSurvivesThePurgeWhileOtherOldPublishedRowsDoNot() {
    String attempt = UUID.randomUUID().toString();
    UUID notEvaluated = insertPublished("SCORE_NOT_EVALUATED", attempt, 90);
    UUID calculated = insertPublished("SCORE_CALCULATED", attempt, 90);
    UUID deferred = insertPublished("SCORE_DEFERRED", attempt, 90);

    outbox.purgePublished(RETENTION_DAYS);

    assertThat(exists(notEvaluated)).isTrue();
    assertThat(exists(calculated)).isFalse();
    assertThat(exists(deferred)).isFalse();
    assertThat(outbox.exists("SCORE_NOT_EVALUATED", attempt)).isTrue();
  }

  @Test
  void aRecentRowOfAnyTypeIsKeptAndOtherTypesDoNotCountAsNotEvaluated() {
    String attempt = UUID.randomUUID().toString();
    UUID calculated = insertPublished("SCORE_CALCULATED", attempt, 1);
    UUID deferred = insertPublished("SCORE_DEFERRED", attempt, 1);

    outbox.purgePublished(RETENTION_DAYS);

    assertThat(exists(calculated)).isTrue();
    assertThat(exists(deferred)).isTrue();
    assertThat(outbox.exists("SCORE_NOT_EVALUATED", attempt)).isFalse();
  }

  private UUID insertPublished(String eventType, String messageKey, int ageDays) {
    UUID eventId = UUID.randomUUID();
    outbox.insert(
        new EventEnvelope<>(
            eventId,
            eventType,
            OffsetDateTime.now(),
            "tema-07-llm-service",
            Map.of("attemptId", messageKey)),
        KafkaTopics.LLM_EVENTS,
        messageKey,
        "req-1",
        null);
    jdbc.update(
        "update llm.event_outbox set published_at = now() - (? * interval '1 day')"
            + " where event_id = ?",
        ageDays,
        eventId);
    return eventId;
  }

  private boolean exists(UUID eventId) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "select exists (select 1 from llm.event_outbox where event_id = ?)",
            Boolean.class,
            eventId));
  }
}
