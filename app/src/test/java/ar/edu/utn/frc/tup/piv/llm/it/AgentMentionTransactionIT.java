package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionEventService;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.AgentMentionListener;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.DeadLetterPublisher;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.EventCourseOwnership;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.InboundEventGate;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.KafkaConsumedEventsRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Regresión de la frontera real del listener, incluyendo el proxy transaccional Spring. */
class AgentMentionTransactionIT extends AbstractIntegrationIT {
  private static final UUID IT_ORGANIZATION = UUID.nameUUIDFromBytes("it-org".getBytes());
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private KafkaConsumedEventsRepository consumed;
  @Autowired private KafkaEventProducer producer;
  @Autowired private DeadLetterPublisher deadLetters;

  @Test
  void failureWritingTheOutboxRollsBackTheConsumedMarkerAndAllowsRedelivery() throws Exception {
    var mentions = mock(AgentMentionEventService.class);
    when(mentions.resolve(any(), any())).thenReturn(new AgentMentionEventService.Resolution(
        AgentMentionEventService.Status.QUOTA_EXCEEDED, null, List.of(), null, "ai_balance_exhausted"));
    var failingProducer = mock(KafkaEventProducer.class);
    when(failingProducer.enqueueForCourse(any(), any(), any(), any(), any()))
        .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("synthetic outbox failure"));
    UUID request = UUID.randomUUID();
    UUID event = UUID.randomUUID();
    String envelope = json.writeValueAsString(Map.of("event_id", event, "event_type", "CHAT_AGENT_MENTIONED",
        "event_version", 1, "timestamp", "2026-10-24T10:00:00Z", "producer", "tema-11-chat",
        "payload", Map.of("request_id", request, "course_cohort_id", owned(UUID.randomUUID()),
            "context_type", "COURSE_CHANNEL", "context_id", "channel", "message_id", "message",
            "sender_user_id", UUID.randomUUID(), "sender_role", "student", "text", "consulta",
            "mentioned_at", "2026-10-24T10:00:00Z")));
    Map<String, Object> headers = Map.of(IdentityHeaders.REQUEST_ID, request.toString(),
        IdentityHeaders.TRACEPARENT, "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");
    var failed = new AgentMentionListener(mentions, gate(consumed), deadLetters, failingProducer, json, transactionManager);
    assertThatThrownBy(() -> failed.onMessage(envelope, request.toString(), KafkaTopics.CHAT_EVENTS, headers))
        .isInstanceOf(org.springframework.dao.DataAccessException.class);
    assertThat(consumed.wasConsumed(event)).isFalse();
    var retry = new AgentMentionListener(mentions, gate(consumed), deadLetters, producer, json, transactionManager);
    retry.onMessage(envelope, request.toString(), KafkaTopics.CHAT_EVENTS, headers);
    retry.onMessage(envelope, request.toString(), KafkaTopics.CHAT_EVENTS, headers);
    assertThat(consumed.wasConsumed(event)).isTrue();
    assertThat(jdbc.queryForObject("select count(*) from llm.event_outbox where message_key = ?",
        Integer.class, request.toString())).isEqualTo(1);
    assertThat(jdbc.queryForObject("select payload::text from llm.event_outbox where message_key = ?",
        String.class, request.toString())).contains("ai_balance_exhausted");
  }

  @Test
  void resolvingAMentionDoesNotHoldTheConsumersDatabaseTransaction() {
    var mentions = mock(AgentMentionEventService.class);
    when(mentions.resolve(any(), any())).thenAnswer(invocation -> {
      assertThat(TransactionSynchronizationManager.isActualTransactionActive())
          .as("la admisión y el proveedor no pueden heredar la transacción Kafka").isFalse();
      return new AgentMentionEventService.Resolution(
          AgentMentionEventService.Status.NO_SOURCE, "Sin fuentes", List.of(), null);
    });
    var target = new AgentMentionListener(mentions, gate(consumed), deadLetters, producer, json, transactionManager);
    var factory = new ProxyFactory(target);
    factory.setProxyTargetClass(true);
    factory.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
    var listener = (AgentMentionListener) factory.getProxy();
    UUID request = UUID.randomUUID();
    UUID event = UUID.randomUUID();
    String payload = "{\"request_id\":\"" + request + "\",\"course_cohort_id\":\"" + owned(UUID.randomUUID())
        + "\",\"context_type\":\"COURSE_CHANNEL\",\"context_id\":\"channel\",\"message_id\":\"message\","
        + "\"sender_user_id\":\"" + UUID.randomUUID() + "\",\"sender_role\":\"student\",\"text\":\"consulta\","
        + "\"mentioned_at\":\"2026-10-24T10:00:00Z\"}";
    String envelope = "{\"event_id\":\"" + event + "\",\"event_type\":\"CHAT_AGENT_MENTIONED\","
        + "\"event_version\":1,\"timestamp\":\"2026-10-24T10:00:00Z\",\"producer\":\"tema-11-chat\","
        + "\"payload\":" + payload + "}";

    listener.onMessage(envelope, request.toString(), KafkaTopics.CHAT_EVENTS, Map.of(
        IdentityHeaders.REQUEST_ID, request.toString(),
        IdentityHeaders.TRACEPARENT, "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"));

    assertThat(jdbc.queryForObject("select count(*) from llm.event_outbox where message_key = ?",
        Integer.class, request.toString())).isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.kafka_consumed_events where event_id = ?",
        Integer.class, event)).isEqualTo(1);
  }

  /** Registers the course owner, as the platform does before any course event. */
  private UUID owned(UUID course) {
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
        + " on conflict do nothing", course, IT_ORGANIZATION);
    return course;
  }

  private static InboundEventGate gate(KafkaConsumedEventsRepository consumed) {
    EventCourseOwnership ownership = mock(EventCourseOwnership.class);
    when(ownership.claim(any(), any())).thenReturn(IT_ORGANIZATION);
    return new InboundEventGate(consumed, ownership, new OrganizationScopeContext("on"));
  }
}
