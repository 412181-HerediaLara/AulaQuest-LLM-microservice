package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** El outbox contra Postgres real: un Kafka caído no debe sacar filas válidas del poll. */
class EventOutboxAttemptsIT extends AbstractIntegrationIT {

  @Autowired private EventOutboxRepository outbox;

  @Test
  void repeatedKafkaFailuresNeverRemoveAValidRowFromThePoll() {
    UUID eventId = insertRow();

    for (int i = 0; i < EventOutboxRepository.MAX_PUBLISH_ATTEMPTS * 2; i++) {
      outbox.recordAttemptFailure(eventId);
    }

    assertThat(pendingIds()).contains(eventId);
  }

  @Test
  void markUnpublishableRemovesTheRowFromThePoll() {
    UUID eventId = insertRow();

    outbox.markUnpublishable(eventId);

    assertThat(pendingIds()).doesNotContain(eventId);
  }

  private UUID insertRow() {
    UUID eventId = UUID.randomUUID();
    outbox.insert(
        new EventEnvelope(
            eventId,
            "SCORE_CALCULATED",
            OffsetDateTime.now(),
            "tema-07-llm-service",
            Map.of("attemptId", "a-1")),
        KafkaTopics.LLM_EVENTS,
        "k-" + eventId,
        "req-1",
        null);
    return eventId;
  }

  private java.util.List<UUID> pendingIds() {
    return outbox.findUnpublished(10_000).stream()
        .map(EventOutboxRepository.OutboxRow::eventId)
        .toList();
  }
}
