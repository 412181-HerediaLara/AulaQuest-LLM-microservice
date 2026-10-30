package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionEventService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.MentionSource;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.AgentMentionResolvedPayload;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class AgentMentionListenerTest {
  private static final String TRACEPARENT = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
  private static final UUID REQUEST = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID SENDER = UUID.randomUUID();

  private AgentMentionEventService mentions;
  private KafkaConsumedEventsRepository consumedEvents;
  private DeadLetterPublisher deadLetters;
  private KafkaEventProducer events;
  private AgentMentionListener listener;
  private final EventCourseOwnership ownership = mock(EventCourseOwnership.class);
  private final OrganizationScopeContext scope = new OrganizationScopeContext("on");

  @BeforeEach
  void setUp() {
    mentions = mock(AgentMentionEventService.class);
    consumedEvents = mock(KafkaConsumedEventsRepository.class);
    deadLetters = mock(DeadLetterPublisher.class);
    events = mock(KafkaEventProducer.class);
    var manager = mock(PlatformTransactionManager.class);
    when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    listener = new AgentMentionListener(mentions,
        new InboundEventGate(consumedEvents, ownership, scope),
        deadLetters, events, new ObjectMapper(), manager);
    when(consumedEvents.tryReserve(any(), any(), any(), any())).thenReturn(true);
    when(ownership.claim(any(), any())).thenReturn(TestOrganization.ID);
  }

  private static Map<String, Object> headers() {
    return Map.of(IdentityHeaders.TRACEPARENT, TRACEPARENT.getBytes(StandardCharsets.UTF_8),
        IdentityHeaders.REQUEST_ID, "req-1".getBytes(StandardCharsets.UTF_8));
  }

  private static String envelope(String eventType, String producer, String payload) {
    return "{\"event_id\":\"" + UUID.randomUUID() + "\",\"event_type\":\"" + eventType + "\","
        + "\"event_version\":1,\"timestamp\":\"2026-10-22T11:00:00Z\",\"producer\":\"" + producer + "\","
        + "\"payload\":" + payload + "}";
  }

  private static String payload(String contextType) {
    return "{\"request_id\":\"" + REQUEST + "\",\"course_cohort_id\":\"" + COURSE + "\","
        + "\"context_type\":\"" + contextType + "\",\"context_id\":\"place-1\",\"message_id\":\"msg-1\","
        + "\"sender_user_id\":\"" + SENDER + "\",\"sender_role\":\"student\","
        + "\"text\":\"@agente ¿qué es un puntero?\","
        + "\"context\":{\"thread_title\":\"Duda\",\"recent_messages\":[{\"role\":\"teacher\",\"text\":\"Hola\"}]},"
        + "\"mentioned_at\":\"2026-10-22T10:59:59Z\"}";
  }

  @Test
  void aChatMentionIsResolvedAndTheResultGoesOutOnLlmEvents() {
    var citation = new AgentMentionService.Citation(UUID.randomUUID(), "Apunte", 4, 2, "x".repeat(400));
    when(mentions.resolve(any(), any())).thenReturn(new AgentMentionEventService.Resolution(
        AgentMentionEventService.Status.ANSWERED, "Un puntero guarda una dirección.", List.of(citation), null));

    listener.onMessage(envelope(AgentMentionListener.CHAT_MENTIONED, AgentMentionListener.CHAT_PRODUCER,
        payload("COURSE_CHANNEL")), REQUEST.toString(), KafkaTopics.CHAT_EVENTS, headers());

    ArgumentCaptor<AgentMentionService.Request> request = ArgumentCaptor.forClass(AgentMentionService.Request.class);
    ArgumentCaptor<CallerIdentity> actor = ArgumentCaptor.forClass(CallerIdentity.class);
    verify(mentions).resolve(request.capture(), actor.capture());
    assertThat(request.getValue().messageId()).isEqualTo(REQUEST.toString());
    assertThat(request.getValue().threadId()).isEqualTo("place-1");
    assertThat(request.getValue().context().source()).isEqualTo(MentionSource.CHAT_EVENT);
    assertThat(request.getValue().context().triggerMessageId()).isEqualTo("msg-1");
    assertThat(request.getValue().context().background().threadTitle()).isEqualTo("Duda");
    assertThat(actor.getValue().serviceId()).isEqualTo(AgentMentionListener.CHAT_PRODUCER);
    assertThat(actor.getValue().delegatedUserId()).isEqualTo(SENDER);

    ArgumentCaptor<AgentMentionResolvedPayload> sent = ArgumentCaptor.forClass(AgentMentionResolvedPayload.class);
    verify(events).enqueueForCourse(eq(KafkaTopics.LLM_EVENTS), eq(REQUEST.toString()), eq(AgentMentionListener.RESOLVED),
        sent.capture(), any());
    AgentMentionResolvedPayload resolved = sent.getValue();
    assertThat(resolved.source()).isEqualTo("CHAT");
    assertThat(resolved.status()).isEqualTo("ANSWERED");
    assertThat(resolved.requestId()).isEqualTo(REQUEST);
    assertThat(resolved.courseCohortId()).isEqualTo(COURSE);
    assertThat(resolved.place().contextType()).isEqualTo("COURSE_CHANNEL");
    assertThat(resolved.place().contextId()).isEqualTo("place-1");
    assertThat(resolved.place().messageId()).isEqualTo("msg-1");
    assertThat(resolved.citations()).singleElement()
        .satisfies(c -> assertThat(c.excerpt()).hasSize(AgentMentionListener.EXCERPT_MAX_CHARS));
  }

  @Test
  void aMentionIsResolvedInsideTheOrganizationOfTheEvent() {
    when(mentions.resolve(any(), any())).thenAnswer(invocation -> {
      assertThat(scope.requireOrganizationId()).isEqualTo(TestOrganization.ID);
      return new AgentMentionEventService.Resolution(
          AgentMentionEventService.Status.DISCARDED, null, null, null);
    });

    listener.onMessage(envelope(AgentMentionListener.CHAT_MENTIONED,
            AgentMentionListener.CHAT_PRODUCER, payload("COURSE_CHANNEL")),
        REQUEST.toString(), KafkaTopics.CHAT_EVENTS, headers());

    verify(mentions).resolve(any(), any());
    assertThat(scope.organizationId()).isEmpty();
  }

  @Test
  void aMentionWithoutOrganizationIsRefusedSoItIsRetriedAndDeadLettered() {
    org.mockito.Mockito.doThrow(new EventCourseOwnership.MissingOrganizationException("none"))
        .when(ownership).claim(any(), eq(COURSE));

    org.assertj.core.api.Assertions.assertThatThrownBy(() -> listener.onMessage(
            envelope(AgentMentionListener.CHAT_MENTIONED, AgentMentionListener.CHAT_PRODUCER,
                payload("COURSE_CHANNEL")), REQUEST.toString(), KafkaTopics.CHAT_EVENTS, headers()))
        .isInstanceOf(EventCourseOwnership.MissingOrganizationException.class);

    verify(mentions, never()).resolve(any(), any());
  }

  @Test
  void aForumMentionComesFromCommunityAndAnswersWithTheCommunitySource() {
    when(mentions.resolve(any(), any()))
        .thenReturn(new AgentMentionEventService.Resolution(AgentMentionEventService.Status.DISCARDED, null, null, null));

    listener.onMessage(envelope(AgentMentionListener.COMMUNITY_MENTIONED, AgentMentionListener.COMMUNITY_PRODUCER,
        payload("FORUM_ANSWER")), REQUEST.toString(), KafkaTopics.COMMUNITY_EVENTS, headers());

    ArgumentCaptor<AgentMentionResolvedPayload> sent = ArgumentCaptor.forClass(AgentMentionResolvedPayload.class);
    verify(events).enqueueForCourse(anyString(), anyString(), anyString(), sent.capture(), any());
    assertThat(sent.getValue().source()).isEqualTo("COMMUNITY");
    assertThat(sent.getValue().status()).isEqualTo("DISCARDED");
    assertThat(sent.getValue().citations()).isEmpty();
  }

  @Test
  void otherEventsOfTheTopicsAndUnreadableBodiesAreIgnored() {
    listener.onMessage(envelope("MESSAGE_MODERATED", AgentMentionListener.CHAT_PRODUCER, "{}"), "k",
        KafkaTopics.CHAT_EVENTS, headers());
    listener.onMessage(envelope(AgentMentionListener.COMMUNITY_MENTIONED, AgentMentionListener.COMMUNITY_PRODUCER,
        payload("FORUM_POST")), "k", KafkaTopics.CHAT_EVENTS, headers());
    listener.onMessage("no es json", "k", KafkaTopics.COMMUNITY_EVENTS, headers());

    verifyNoInteractions(mentions, deadLetters, events);
  }

  @Test
  void anotherProducerOrAMismatchedPlaceGoesToTheDeadLetter() {
    listener.onMessage(envelope(AgentMentionListener.CHAT_MENTIONED, "tema-99-intruso", payload("COURSE_CHANNEL")),
        "k", KafkaTopics.CHAT_EVENTS, headers());
    listener.onMessage(envelope(AgentMentionListener.CHAT_MENTIONED, AgentMentionListener.CHAT_PRODUCER,
        payload("FORUM_POST")), "k", KafkaTopics.CHAT_EVENTS, headers());

    verify(deadLetters).send(eq(KafkaTopics.CHAT_EVENTS), eq("k"), anyString(), contains("productor distinto"));
    verify(deadLetters).send(eq(KafkaTopics.CHAT_EVENTS), eq("k"), anyString(), contains("context_type"));
    verifyNoInteractions(mentions, events);
  }

  @Test
  void withoutCorrelationHeadersTheEventIsRejected() {
    listener.onMessage(envelope(AgentMentionListener.CHAT_MENTIONED, AgentMentionListener.CHAT_PRODUCER,
        payload("COURSE_CHANNEL")), "k", KafkaTopics.CHAT_EVENTS, Map.of());

    verify(deadLetters).send(eq(KafkaTopics.CHAT_EVENTS), eq("k"), anyString(), anyString());
    verifyNoInteractions(mentions);
  }

  @Test
  void aRedeliveredEventIsNotResolvedTwice() {
    when(consumedEvents.wasConsumed(any())).thenReturn(true);

    listener.onMessage(envelope(AgentMentionListener.CHAT_MENTIONED, AgentMentionListener.CHAT_PRODUCER,
        payload("COURSE_CHANNEL")), "k", KafkaTopics.CHAT_EVENTS, headers());

    verifyNoInteractions(mentions, events);
  }

  @Test
  void aResultAlreadyEnqueuedForTheSameRequestIsNotSentAgain() {
    when(mentions.resolve(any(), any()))
        .thenReturn(new AgentMentionEventService.Resolution(AgentMentionEventService.Status.FAILED, null, null, null));
    when(events.alreadyEnqueued(AgentMentionListener.RESOLVED, REQUEST.toString())).thenReturn(true);

    listener.onMessage(envelope(AgentMentionListener.CHAT_MENTIONED, AgentMentionListener.CHAT_PRODUCER,
        payload("COURSE_CHANNEL")), "k", KafkaTopics.CHAT_EVENTS, headers());

    verify(events, never()).enqueueForCourse(anyString(), anyString(), anyString(), any(), any());
  }

  @Test
  void aLongReplyIsCutToTheContractLimit() {
    when(mentions.resolve(any(), any())).thenReturn(new AgentMentionEventService.Resolution(
        AgentMentionEventService.Status.ANSWERED, "x".repeat(AgentMentionListener.REPLY_TEXT_MAX_CHARS + 1),
        List.of(), null));

    listener.onMessage(envelope(AgentMentionListener.CHAT_MENTIONED, AgentMentionListener.CHAT_PRODUCER,
        payload("COURSE_CHANNEL")), REQUEST.toString(), KafkaTopics.CHAT_EVENTS, headers());

    ArgumentCaptor<AgentMentionResolvedPayload> sent = ArgumentCaptor.forClass(AgentMentionResolvedPayload.class);
    verify(events).enqueueForCourse(anyString(), anyString(), anyString(), sent.capture(), any());
    assertThat(sent.getValue().replyText()).hasSize(AgentMentionListener.REPLY_TEXT_MAX_CHARS);
  }

  @Test
  void aFailedEnqueuePropagatesSoTheTransactionRollsBack() {
    when(mentions.resolve(any(), any()))
        .thenReturn(new AgentMentionEventService.Resolution(AgentMentionEventService.Status.ANSWERED, "ok", null, null));
    when(events.enqueueForCourse(anyString(), anyString(), anyString(), any(), any()))
        .thenThrow(new IllegalStateException("outbox caído"));

    assertThatThrownBy(() -> listener.onMessage(envelope(AgentMentionListener.CHAT_MENTIONED,
        AgentMentionListener.CHAT_PRODUCER, payload("COURSE_CHANNEL")), REQUEST.toString(),
        KafkaTopics.CHAT_EVENTS, headers()))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void contradictoryOrganizationIsDeadLetteredBeforeReservingOrResolving() {
    String raw = withOrganization(envelope(AgentMentionListener.CHAT_MENTIONED, AgentMentionListener.CHAT_PRODUCER,
        payload("COURSE_CHANNEL")), TestOrganization.ID);

    listener.onMessage(raw, REQUEST.toString(), KafkaTopics.CHAT_EVENTS,
        headersWithOrganization(UUID.randomUUID()));

    verify(deadLetters).send(eq(KafkaTopics.CHAT_EVENTS), eq(REQUEST.toString()), eq(raw),
        contains("organization_id"));
    verify(consumedEvents, never()).tryReserve(any(), any(), any(), any());
    verify(ownership, never()).claim(any(), any());
    verifyNoInteractions(mentions, events);
  }

  @Test
  void organizationOnlyInTheHeaderIsStillProcessed() {
    when(mentions.resolve(any(), any())).thenReturn(new AgentMentionEventService.Resolution(
        AgentMentionEventService.Status.ANSWERED, "ok", List.of(), null));

    listener.onMessage(envelope(AgentMentionListener.CHAT_MENTIONED, AgentMentionListener.CHAT_PRODUCER,
        payload("COURSE_CHANNEL")), REQUEST.toString(), KafkaTopics.CHAT_EVENTS,
        headersWithOrganization(UUID.randomUUID()));

    verify(mentions).resolve(any(), any());
    verify(deadLetters, never()).send(anyString(), anyString(), anyString(), anyString());
  }

  private static Map<String, Object> headersWithOrganization(UUID organization) {
    var received = new java.util.HashMap<>(headers());
    received.put(EventEnvelope.ORGANIZATION_FIELD, organization.toString().getBytes(StandardCharsets.UTF_8));
    return received;
  }

  private static String withOrganization(String envelope, UUID organization) {
    return envelope.replace("\"payload\":",
        "\"" + EventEnvelope.ORGANIZATION_FIELD + "\":\"" + organization + "\",\"payload\":");
  }
}
