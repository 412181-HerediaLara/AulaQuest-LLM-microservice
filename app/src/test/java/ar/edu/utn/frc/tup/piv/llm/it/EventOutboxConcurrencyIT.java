package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRelay;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.messaging.Message;
import org.springframework.transaction.PlatformTransactionManager;

/** Real PostgreSQL locks remain owned until Kafka acknowledges each event. */
class EventOutboxConcurrencyIT extends AbstractIntegrationIT {
  @Autowired private PlatformTransactionManager transactionManager;

  @Test
  void replicasSkipInFlightRowsAndPreserveOrderWithinAKey() throws Exception {
    var repository = spy(new EventOutboxRepository(jdbc, json));
    String key = "concurrency-" + UUID.randomUUID();
    UUID first = insert(repository, key);
    UUID second = insert(repository, key);
    UUID independent = insert(repository, key + "-independent");
    // The ordering is explicit, independent of database clock resolution.
    jdbc.update("update llm.event_outbox set created_at = now() - interval '2 seconds'"
        + " where event_id = ?", first);
    jdbc.update("update llm.event_outbox set created_at = now() - interval '1 second'"
        + " where event_id = ?", second);
    var rows = repository.findUnpublished(100_000).stream()
        .filter(row -> List.of(first, second, independent).contains(row.eventId())).toList();
    doReturn(rows).when(repository).findUnpublished(anyInt());
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    var acknowledged = new CompletableFuture<SendResult<String, String>>();
    var sending = new CountDownLatch(1);
    when(kafka.send(any(Message.class))).thenAnswer(call -> {
      Message<?> message = call.getArgument(0);
      if (first.toString().equals(message.getHeaders().get("eventId"))) {
        sending.countDown();
        return acknowledged;
      }
      return CompletableFuture.completedFuture(null);
    });
    var relayOne = relay(repository, kafka);
    var relayTwo = relay(repository, kafka);

    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var running = workers.submit(relayOne::publishPending);
      try {
        assertThat(sending.await(5, TimeUnit.SECONDS)).isTrue();
        workers.submit(relayTwo::publishPending).get(5, TimeUnit.SECONDS);
        assertThat(published(first)).isFalse();
        assertThat(published(second)).isFalse();
        assertThat(published(independent)).isTrue();
        verify(kafka, times(2)).send(any(Message.class));
      } finally {
        acknowledged.complete(null);
      }
      running.get(5, TimeUnit.SECONDS);
    }
    assertThat(published(first)).isTrue();
    assertThat(published(second)).isTrue();
    verify(kafka, times(3)).send(any(Message.class));
    // Stale candidates are rechecked under lock and cannot be sent again.
    relayTwo.publishPending();
    verify(kafka, times(3)).send(any(Message.class));
  }

  @Test
  void failedBrokerSendRemainsPendingAndCanBeRetriedWithTheSameEventId() {
    var repository = spy(new EventOutboxRepository(jdbc, json));
    UUID id = insert(repository, "retry-" + UUID.randomUUID());
    var rows = repository.findUnpublished(100_000).stream()
        .filter(row -> id.equals(row.eventId())).toList();
    doReturn(rows).when(repository).findUnpublished(anyInt());
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    when(kafka.send(any(Message.class)))
        .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")))
        .thenReturn(CompletableFuture.completedFuture(null));
    var relay = relay(repository, kafka);

    relay.publishPending();
    assertThat(published(id)).isFalse();
    assertThat(jdbc.queryForObject("select attempts from llm.event_outbox where event_id = ?",
        Integer.class, id)).isEqualTo(1);
    relay.publishPending();
    assertThat(published(id)).isTrue();
    verify(kafka, times(2)).send(any(Message.class));
  }

  private UUID insert(EventOutboxRepository repository, String key) {
    UUID id = UUID.randomUUID();
    repository.insert(new EventEnvelope(id, "SCORE_CALCULATED", OffsetDateTime.now(),
        "tema-07-llm-service", Map.of("score", 70)), KafkaTopics.LLM_EVENTS, key, "req", null);
    return id;
  }

  private boolean published(UUID id) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select published_at is not null from llm.event_outbox where event_id = ?",
        Boolean.class, id));
  }

  private EventOutboxRelay relay(EventOutboxRepository repository,
      KafkaTemplate<String, String> kafka) {
    return new EventOutboxRelay(repository, kafka, json, 30, transactionManager,
        10000);
  }
}
