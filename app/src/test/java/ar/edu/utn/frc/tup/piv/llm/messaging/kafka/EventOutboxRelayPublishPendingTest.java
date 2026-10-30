package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.support.SendResult;
import org.springframework.messaging.Message;
import org.springframework.transaction.PlatformTransactionManager;

class EventOutboxRelayPublishPendingTest {

  private static final String TRACEPARENT =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

  @Test
  void aLegacyRowThatStoredOnlyTheTraceIdIsPublishedWithAValidTraceparent() {
    var row =
        new EventOutboxRepository.OutboxRow(
            new EventOutboxRepository.EventIdentity(UUID.randomUUID(), KafkaTopics.LLM_EVENTS, "k"),
            new EventOutboxRepository.EventMetadata(
                "SCORE_CALCULATED", "tema-07-llm-service", OffsetDateTime.now()),
            new EventOutboxRepository.Delivery(
                "{}",
                new EventOutboxRepository.OutboxRow.Correlation(
                    " ", "4bf92f3577b34da6a3ce929d0e0e4736"),
                0));

    assertThat(TraceContext.isValidTraceparent(EventOutboxRelay.traceparent(row))).isTrue();
    assertThat(EventOutboxRelay.requestId(row)).isEqualTo(row.eventId().toString());
  }

  @Test
  void publishPendingPublishesRowsWithTheirCorrelationHeadersAndMarksThemPublished() {
    var outbox = mock(EventOutboxRepository.class);
    org.mockito.Mockito.lenient().when(outbox.lockUnpublished(any(UUID.class))).thenReturn(true);
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    when(kafka.send(any(Message.class)))
        .thenReturn(CompletableFuture.<SendResult<String, String>>completedFuture(null));
    UUID idOne = UUID.randomUUID();
    UUID idTwo = UUID.randomUUID();
    UUID organizationId = UUID.randomUUID();
    when(outbox.findUnpublished(anyInt()))
        .thenReturn(
            List.of(
                new EventOutboxRepository.OutboxRow(
                    new EventOutboxRepository.EventIdentity(
                        idOne, KafkaTopics.LLM_EVENTS, "k1"),
                    new EventOutboxRepository.EventMetadata(
                        "SCORE_CALCULATED", "tema-07-llm-service", OffsetDateTime.now(),
                        organizationId),
                    new EventOutboxRepository.Delivery(
                        "{\"attemptId\":\"a-1\",\"score\":77}",
                        new EventOutboxRepository.OutboxRow.Correlation("req-1", TRACEPARENT),
                        0)),
                new EventOutboxRepository.OutboxRow(
                    new EventOutboxRepository.EventIdentity(
                        idTwo, KafkaTopics.LLM_EVENTS, "k2"),
                    new EventOutboxRepository.EventMetadata(
                        "SCORE_DEFERRED", "tema-07-llm-service", OffsetDateTime.now()),
                    new EventOutboxRepository.Delivery(
                        "{\"attemptId\":\"a-2\"}",
                        new EventOutboxRepository.OutboxRow.Correlation(null, null),
                        0))));
    var relay = new EventOutboxRelay(outbox, kafka, new ObjectMapper(), 30, mock(PlatformTransactionManager.class), 5000);

    relay.publishPending();

    ArgumentCaptor<Message<String>> captor = ArgumentCaptor.forClass(Message.class);
    verify(kafka, times(2)).send(captor.capture());
    Message<String> first = captor.getAllValues().get(0);
    Message<String> second = captor.getAllValues().get(1);
    assertThat(first.getHeaders().get(KafkaHeaders.TOPIC)).isEqualTo(KafkaTopics.LLM_EVENTS);
    assertThat(first.getHeaders().get(KafkaHeaders.KEY)).isEqualTo("k1");
    assertThat(first.getHeaders().get("eventId")).isEqualTo(idOne.toString());
    assertThat(first.getHeaders().get("eventType")).isEqualTo("SCORE_CALCULATED");
    assertThat(first.getHeaders().get("traceparent")).isEqualTo(TRACEPARENT);
    assertThat(first.getHeaders().get("X-Request-Id")).isEqualTo("req-1");
    // Header opcional con el mismo valor que el campo del sobre; sin organización no va.
    assertThat(first.getHeaders().get("organization_id")).isEqualTo(organizationId.toString());
    assertThat(second.getHeaders().containsKey("organization_id")).isFalse();
    // Sin correlación guardada, los headers obligatorios no salen vacíos.
    assertThat(TraceContext.isValidTraceparent((String) second.getHeaders().get("traceparent")))
        .isTrue();
    assertThat(second.getHeaders().get("X-Request-Id")).isEqualTo(idTwo.toString());
    verify(outbox).markPublished(idOne);
    verify(outbox).markPublished(idTwo);
  }

  @Test
  void publishPendingDoesNothingWhenTheOutboxIsEmpty() {
    var outbox = mock(EventOutboxRepository.class);
    org.mockito.Mockito.lenient().when(outbox.lockUnpublished(any(UUID.class))).thenReturn(true);
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    when(outbox.findUnpublished(anyInt())).thenReturn(List.of());
    var relay = new EventOutboxRelay(outbox, kafka, new ObjectMapper(), 30, mock(PlatformTransactionManager.class), 5000);

    relay.publishPending();

    verify(kafka, never()).send(any(Message.class));
    verify(outbox, never()).markPublished(any(UUID.class));
  }

  @Test
  void aFailedSendIsRecordedForTheNextPoll() {
    var outbox = mock(EventOutboxRepository.class);
    org.mockito.Mockito.lenient().when(outbox.lockUnpublished(any(UUID.class))).thenReturn(true);
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    CompletableFuture<SendResult<String, String>> failed = new CompletableFuture<>();
    failed.completeExceptionally(new RuntimeException("broker down"));
    when(kafka.send(any(Message.class))).thenReturn(failed);
    UUID idOne = UUID.randomUUID();
    when(outbox.findUnpublished(anyInt()))
        .thenReturn(
            List.of(
                new EventOutboxRepository.OutboxRow(
                    new EventOutboxRepository.EventIdentity(
                        idOne, KafkaTopics.LLM_EVENTS, "k1"),
                    new EventOutboxRepository.EventMetadata(
                        "SCORE_CALCULATED", "tema-07-llm-service", OffsetDateTime.now()),
                    new EventOutboxRepository.Delivery(
                        "{\"attemptId\":\"a-1\"}",
                        new EventOutboxRepository.OutboxRow.Correlation("req-1", "tp-1"),
                        0))));
    var relay = new EventOutboxRelay(outbox, kafka, new ObjectMapper(), 30, mock(PlatformTransactionManager.class), 5000);

    relay.publishPending();

    verify(outbox).recordAttemptFailure(idOne);
    verify(outbox, never()).markCorrupt(any(UUID.class));
    verify(outbox, never()).markPublished(any(UUID.class));
  }

  @Test
  void aCorruptPayloadRowDoesNotStopTheLoopAndRecordsTheAttemptFailure() {
    var outbox = mock(EventOutboxRepository.class);
    org.mockito.Mockito.lenient().when(outbox.lockUnpublished(any(UUID.class))).thenReturn(true);
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    when(kafka.send(any(Message.class)))
        .thenReturn(CompletableFuture.<SendResult<String, String>>completedFuture(null));
    UUID corruptId = UUID.randomUUID();
    UUID goodId = UUID.randomUUID();
    when(outbox.findUnpublished(anyInt()))
        .thenReturn(
            List.of(
                new EventOutboxRepository.OutboxRow(
                    new EventOutboxRepository.EventIdentity(
                        corruptId, KafkaTopics.LLM_EVENTS, "k1"),
                    new EventOutboxRepository.EventMetadata(
                        "SCORE_CALCULATED", "tema-07-llm-service", OffsetDateTime.now()),
                    new EventOutboxRepository.Delivery(
                        "not valid json {{{",
                        new EventOutboxRepository.OutboxRow.Correlation("req-1", TRACEPARENT),
                        0)),
                new EventOutboxRepository.OutboxRow(
                    new EventOutboxRepository.EventIdentity(
                        goodId, KafkaTopics.LLM_EVENTS, "k2"),
                    new EventOutboxRepository.EventMetadata(
                        "SCORE_CALCULATED", "tema-07-llm-service", OffsetDateTime.now()),
                    new EventOutboxRepository.Delivery(
                        "{\"score\":77}",
                        new EventOutboxRepository.OutboxRow.Correlation("req-2", TRACEPARENT),
                        0))));
    var relay = new EventOutboxRelay(outbox, kafka, new ObjectMapper(), 30, mock(PlatformTransactionManager.class), 5000);

    relay.publishPending();

    verify(outbox).markCorrupt(corruptId);
    verify(outbox, never()).recordAttemptFailure(corruptId);
    verify(outbox, never()).markPublished(corruptId);
    verify(outbox).markPublished(goodId);
  }

  @Test
  void aSendThatThrowsIllegalStateIsATransientFailureNotACorruptRow() {
    var outbox = mock(EventOutboxRepository.class);
    org.mockito.Mockito.lenient().when(outbox.lockUnpublished(any(UUID.class))).thenReturn(true);
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    when(kafka.send(any(Message.class))).thenThrow(new IllegalStateException("producer closed"));
    UUID validId = UUID.randomUUID();
    when(outbox.findUnpublished(anyInt()))
        .thenReturn(
            List.of(
                new EventOutboxRepository.OutboxRow(
                    new EventOutboxRepository.EventIdentity(
                        validId, KafkaTopics.LLM_EVENTS, "k1"),
                    new EventOutboxRepository.EventMetadata(
                        "SCORE_CALCULATED", "tema-07-llm-service", OffsetDateTime.now()),
                    new EventOutboxRepository.Delivery(
                        "{\"score\":77}",
                        new EventOutboxRepository.OutboxRow.Correlation("req-1", TRACEPARENT),
                        0))));
    var relay = new EventOutboxRelay(outbox, kafka, new ObjectMapper(), 30, mock(PlatformTransactionManager.class), 5000);

    relay.publishPending();

    verify(outbox).recordAttemptFailure(validId);
    verify(outbox, never()).markCorrupt(validId);
  }

  @Test
  void purgePublishedDelegatesToTheRepositoryWithTheConfiguredRetentionDays() {
    var outbox = mock(EventOutboxRepository.class);
    org.mockito.Mockito.lenient().when(outbox.lockUnpublished(any(UUID.class))).thenReturn(true);
    when(outbox.purgePublished(7)).thenReturn(3);
    var relay = new EventOutboxRelay(outbox, mock(KafkaTemplate.class), new ObjectMapper(), 7, mock(PlatformTransactionManager.class), 5000);

    relay.purgePublished();

    verify(outbox).purgePublished(7);
  }

  @Test
  void reportStuckRowsReadsTheCountWhetherOrNotThereAreStuckRows() {
    var outbox = mock(EventOutboxRepository.class);
    org.mockito.Mockito.lenient().when(outbox.lockUnpublished(any(UUID.class))).thenReturn(true);
    when(outbox.countStuck()).thenReturn(2, 0);
    var relay = new EventOutboxRelay(outbox, mock(KafkaTemplate.class), new ObjectMapper(), 30, mock(PlatformTransactionManager.class), 5000);

    relay.reportStuckRows();
    relay.reportStuckRows();

    verify(outbox, times(2)).countStuck();
  }

  @Test
  void skipsCandidatesClaimedOrPublishedByAnotherReplica() {
    var outbox = mock(EventOutboxRepository.class);
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    var row = pendingRow();
    when(outbox.findUnpublished(anyInt())).thenReturn(List.of(row));
    when(outbox.lockUnpublished(row.eventId())).thenReturn(false);
    var relay = new EventOutboxRelay(outbox, kafka, new ObjectMapper(), 30,
        mock(PlatformTransactionManager.class), 100);

    relay.publishPending();

    verify(kafka, never()).send(any(Message.class));
    verify(outbox, never()).markPublished(any(UUID.class));
  }

  @Test
  void brokerTimeoutCommitsFailureAndLateAcknowledgementCannotMarkTheRow() {
    var outbox = mock(EventOutboxRepository.class);
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    var manager = mock(PlatformTransactionManager.class);
    var row = pendingRow();
    var future = new CompletableFuture<SendResult<String, String>>();
    when(outbox.findUnpublished(anyInt())).thenReturn(List.of(row));
    when(outbox.lockUnpublished(row.eventId())).thenReturn(true);
    when(kafka.send(any(Message.class))).thenReturn(future);
    var relay = new EventOutboxRelay(outbox, kafka, new ObjectMapper(), 30,
        manager, 20);

    relay.publishPending();
    future.complete(null);

    var order = org.mockito.Mockito.inOrder(outbox, manager);
    order.verify(outbox).lockUnpublished(row.eventId());
    order.verify(outbox).recordAttemptFailure(row.eventId());
    order.verify(manager).commit(any());
    verify(outbox, never()).markPublished(any(UUID.class));
  }

  @Test
  void databaseCommitFollowsAcknowledgementAndPublishedMark() {
    var outbox = mock(EventOutboxRepository.class);
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    var manager = mock(PlatformTransactionManager.class);
    var row = pendingRow();
    when(outbox.findUnpublished(anyInt())).thenReturn(List.of(row));
    when(outbox.lockUnpublished(row.eventId())).thenReturn(true);
    when(kafka.send(any(Message.class))).thenReturn(CompletableFuture.completedFuture(null));
    var relay = new EventOutboxRelay(outbox, kafka, new ObjectMapper(), 30,
        manager, 100);

    relay.publishPending();

    var order = org.mockito.Mockito.inOrder(outbox, kafka, manager);
    order.verify(outbox).lockUnpublished(row.eventId());
    order.verify(kafka).send(any(Message.class));
    order.verify(outbox).markPublished(row.eventId());
    order.verify(manager).commit(any());
  }

  private EventOutboxRepository.OutboxRow pendingRow() {
    return new EventOutboxRepository.OutboxRow(
        new EventOutboxRepository.EventIdentity(UUID.randomUUID(), KafkaTopics.LLM_EVENTS, "key"),
        new EventOutboxRepository.EventMetadata("SCORE_CALCULATED", "tema-07-llm-service",
            OffsetDateTime.now()),
        new EventOutboxRepository.Delivery("{}",
            new EventOutboxRepository.OutboxRow.Correlation("req", TRACEPARENT), 0));
  }

  @Test
  void stopsThePollAfterABrokerFailureRatherThanWaitingForEveryCandidate() {
    var outbox = mock(EventOutboxRepository.class);
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    var first = pendingRow();
    var second = pendingRow();
    when(outbox.findUnpublished(anyInt())).thenReturn(List.of(first, second));
    when(outbox.lockUnpublished(first.eventId())).thenReturn(true);
    when(kafka.send(any(Message.class)))
        .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));
    var relay = new EventOutboxRelay(outbox, kafka, new ObjectMapper(), 30,
        mock(PlatformTransactionManager.class), 100);

    relay.publishPending();

    verify(outbox).recordAttemptFailure(first.eventId());
    verify(outbox, never()).lockUnpublished(second.eventId());
    verify(kafka).send(any(Message.class));
  }
}
