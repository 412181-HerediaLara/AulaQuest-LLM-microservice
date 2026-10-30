package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationReversalService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ModerationReversalListenerTest {
  private static final String TRACEPARENT =
      "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
  private static final String KEY = "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d";

  private ModerationReversalService reversals;
  private KafkaConsumedEventsRepository consumedEvents;
  private DeadLetterPublisher deadLetterPublisher;
  private ModerationReversalListener listener;

  @BeforeEach
  void setUp() {
    reversals = mock(ModerationReversalService.class);
    consumedEvents = mock(KafkaConsumedEventsRepository.class);
    deadLetterPublisher = mock(DeadLetterPublisher.class);
    listener =
        new ModerationReversalListener(
            reversals, consumedEvents, deadLetterPublisher, new ObjectMapper());
    when(consumedEvents.tryReserve(any(), any(), any(), any())).thenReturn(true);
  }

  private static Map<String, Object> headers() {
    // Kafka entrega los headers como bytes.
    return Map.of(
        IdentityHeaders.TRACEPARENT, TRACEPARENT.getBytes(StandardCharsets.UTF_8),
        IdentityHeaders.REQUEST_ID, "req-1".getBytes(StandardCharsets.UTF_8));
  }

  private static String envelope(String eventType, String payload) {
    return envelope(eventType, payload, ModerationReversalListener.CHAT_PRODUCER);
  }

  private static String envelope(String eventType, String payload, String producer) {
    return "{\"event_id\":\"" + UUID.randomUUID() + "\","
        + "\"event_type\":\"" + eventType + "\","
        + "\"event_version\":1,"
        + "\"timestamp\":\"2026-10-15T11:00:00.123456Z\","
        + "\"producer\":\"" + producer + "\","
        + "\"payload\":" + payload + "}";
  }

  private static String payload(String messageId, String decisionId, String reversedAt) {
    return "{\"message_id\":" + quoted(messageId)
        + ",\"decision_id\":" + quoted(decisionId)
        + ",\"reversed_at\":" + quoted(reversedAt) + "}";
  }

  private static String quoted(String value) {
    return value == null ? "null" : "\"" + value + "\"";
  }

  @Test
  void validReversalIsReservedAndCounted() {
    UUID decisionId = UUID.randomUUID();

    listener.onMessage(
        envelope(
            ModerationReversalListener.REVERSED,
            payload(KEY, decisionId.toString(), "2026-10-15T11:00:00.5Z")),
        KEY,
        headers());

    verify(consumedEvents)
        .tryReserve(
            any(UUID.class),
            eq(KafkaTopics.CHAT_EVENTS),
            eq(ModerationReversalListener.REVERSED),
            eq(ModerationReversalListener.CONSUMER_GROUP));
    verify(reversals).record(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq(decisionId));
    verifyNoInteractions(deadLetterPublisher);
  }

  @Test
  void duplicateIsIgnored() {
    when(consumedEvents.tryReserve(any(), any(), any(), any())).thenReturn(false);

    listener.onMessage(
        envelope(
            ModerationReversalListener.REVERSED,
            payload(KEY, UUID.randomUUID().toString(), "2026-10-15T11:00:00Z")),
        KEY,
        headers());

    verifyNoInteractions(reversals, deadLetterPublisher);
  }

  @Test
  void otherChatEventsAreIgnored() {
    listener.onMessage(envelope("MODERATION_INCIDENT_CREATED", "{}"), KEY, headers());

    verifyNoInteractions(reversals, consumedEvents, deadLetterPublisher);
  }

  @Test
  void unreadableBodyIsIgnoredWithoutDeadLetter() {
    listener.onMessage("no es json {", KEY, headers());

    verifyNoInteractions(reversals, consumedEvents, deadLetterPublisher);
  }

  @Test
  void missingTraceHeadersGoToDeadLetter() {
    listener.onMessage(
        envelope(
            ModerationReversalListener.REVERSED,
            payload(KEY, UUID.randomUUID().toString(), "2026-10-15T11:00:00Z")),
        KEY,
        Map.of());

    verify(deadLetterPublisher)
        .send(eq(KafkaTopics.CHAT_EVENTS), eq(KEY), any(), contains("traceparent"));
    verify(consumedEvents, never()).tryReserve(any(), any(), any(), any());
    verifyNoInteractions(reversals);
  }

  @Test
  void reversalFromAnotherProducerGoesToDeadLetter() {
    listener.onMessage(
        envelope(
            ModerationReversalListener.REVERSED,
            payload(KEY, UUID.randomUUID().toString(), "2026-10-15T11:00:00Z"),
            "tema-04-practice-service"),
        KEY,
        headers());

    verify(deadLetterPublisher)
        .send(eq(KafkaTopics.CHAT_EVENTS), eq(KEY), any(), contains("productor"));
    verify(consumedEvents, never()).tryReserve(any(), any(), any(), any());
    verifyNoInteractions(reversals);
  }

  @ParameterizedTest
  @ValueSource(strings = {"sin-message", "decision-no-uuid", "sin-decision", "fecha-sin-z", "fecha-rota"})
  void invalidPayloadGoesToDeadLetter(String variant) {
    String decisionId = UUID.randomUUID().toString();
    String body =
        switch (variant) {
          case "sin-message" -> payload(null, decisionId, "2026-10-15T11:00:00Z");
          case "decision-no-uuid" -> payload(KEY, "abc", "2026-10-15T11:00:00Z");
          case "sin-decision" -> payload(KEY, null, "2026-10-15T11:00:00Z");
          case "fecha-sin-z" -> payload(KEY, decisionId, "2026-10-15T11:00:00");
          default -> payload(KEY, decisionId, "ayerZ");
        };

    listener.onMessage(envelope(ModerationReversalListener.REVERSED, body), KEY, headers());

    verify(deadLetterPublisher)
        .send(eq(KafkaTopics.CHAT_EVENTS), eq(KEY), any(), contains("decision_id"));
    verify(consumedEvents, never()).tryReserve(any(), any(), any(), any());
    verifyNoInteractions(reversals);
  }

  @Test
  void contradictoryOrganizationIsDeadLetteredBeforeReservingOrRecording() {
    String raw = envelope(ModerationReversalListener.REVERSED,
        payload(KEY, UUID.randomUUID().toString(), "2026-10-15T11:00:00Z"))
        .replace("\"payload\":", "\"" + EventEnvelope.ORGANIZATION_FIELD + "\":\"" + UUID.randomUUID()
            + "\",\"payload\":");
    var received = new java.util.HashMap<>(headers());
    received.put(EventEnvelope.ORGANIZATION_FIELD, UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));

    listener.onMessage(raw, KEY, received);

    verify(deadLetterPublisher).send(eq(KafkaTopics.CHAT_EVENTS), eq(KEY), eq(raw), contains("organization_id"));
    verify(consumedEvents, never()).tryReserve(any(), any(), any(), any());
    verifyNoInteractions(reversals);
  }

  @Test
  void organizationOnlyInTheHeaderIsStillRecorded() {
    UUID decisionId = UUID.randomUUID();
    var received = new java.util.HashMap<>(headers());
    received.put(EventEnvelope.ORGANIZATION_FIELD, UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));

    listener.onMessage(envelope(ModerationReversalListener.REVERSED,
        payload(KEY, decisionId.toString(), "2026-10-15T11:00:00Z")), KEY, received);

    verify(reversals).record(org.mockito.ArgumentMatchers.anyString(), eq(decisionId));
    verifyNoInteractions(deadLetterPublisher);
  }
}
