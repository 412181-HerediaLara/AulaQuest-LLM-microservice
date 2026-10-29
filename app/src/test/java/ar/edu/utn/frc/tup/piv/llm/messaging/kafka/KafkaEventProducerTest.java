package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.core.env.Environment;

class KafkaEventProducerTest {

  private static final String PARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

  @Test
  void enqueueWritesTheEnvelopeWithTheMdcCorrelationToTheOutbox() {
    var outbox = mock(EventOutboxRepository.class);
    var environment = mock(Environment.class);
    when(environment.getProperty("llm.kafka.producer", KafkaEventProducer.DEFAULT_PRODUCER))
        .thenReturn(KafkaEventProducer.DEFAULT_PRODUCER);
    var producer = new KafkaEventProducer(outbox, environment);
    UUID courseId = UUID.randomUUID();
    when(outbox.findOrganizationOfCourse(courseId)).thenReturn(java.util.Optional.of(UUID.randomUUID()));
    MDC.put("requestId", "req-1");
    MDC.put("traceparent", PARENT);
    try {
      UUID eventId =
          producer.enqueueForCourse(
              KafkaTopics.LLM_EVENTS, "k1", "SCORE_CALCULATED", Map.of("attemptId", "a-1"), courseId);

      assertThat(eventId).isNotNull();
      @SuppressWarnings({"unchecked", "rawtypes"})
      ArgumentCaptor<EventEnvelope> captor = ArgumentCaptor.forClass(EventEnvelope.class);
      ArgumentCaptor<String> traceparent = ArgumentCaptor.forClass(String.class);
      verify(outbox)
          .insert(
              captor.capture(),
              eq(KafkaTopics.LLM_EVENTS),
              eq("k1"),
              eq("req-1"),
              traceparent.capture());
      EventEnvelope envelope = captor.getValue();
      assertThat(envelope.eventId()).isEqualTo(eventId);
      assertThat(envelope.eventType()).isEqualTo("SCORE_CALCULATED");
      assertThat(envelope.producer()).isEqualTo("tema-07-llm-service");
      assertThat(envelope.payload()).isEqualTo(Map.of("attemptId", "a-1"));
      // Hijo del traceparent de la operación: mismo trace-id y flags, parent-id nuevo.
      assertThat(traceparent.getValue())
          .matches("00-4bf92f3577b34da6a3ce929d0e0e4736-[0-9a-f]{16}-01")
          .isNotEqualTo(PARENT);
    } finally {
      MDC.clear();
    }
  }

  @Test
  void withoutCorrelationInTheMdcTheEventGetsANewRequestIdAndARootTraceparent() {
    var outbox = mock(EventOutboxRepository.class);
    var producer = new KafkaEventProducer(outbox, environment());
    UUID courseId = UUID.randomUUID();
    when(outbox.findOrganizationOfCourse(courseId)).thenReturn(java.util.Optional.of(UUID.randomUUID()));

    producer.enqueueForCourse(
        KafkaTopics.LLM_EVENTS, "k1", "SCORE_CALCULATED", Map.of("attemptId", "a-1"), courseId);

    assertThat(UUID.fromString(requestIdOf(outbox))).isNotNull();
    assertThat(TraceContext.isValidTraceparent(traceparentOf(outbox))).isTrue();
  }

  @Test
  void invalidCorrelationInTheMdcIsReplacedInsteadOfBeingPublished() {
    var outbox = mock(EventOutboxRepository.class);
    var producer = new KafkaEventProducer(outbox, environment());
    UUID courseId = UUID.randomUUID();
    when(outbox.findOrganizationOfCourse(courseId)).thenReturn(java.util.Optional.of(UUID.randomUUID()));
    MDC.put("requestId", "x".repeat(TraceContext.MAX_REQUEST_ID_LENGTH + 1));
    MDC.put("traceparent", "tp-1");
    try {
          producer.enqueueForCourse(
              KafkaTopics.LLM_EVENTS, "k1", "SCORE_CALCULATED", Map.of("attemptId", "a-1"), courseId);
    } finally {
      MDC.clear();
    }

    assertThat(UUID.fromString(requestIdOf(outbox))).isNotNull();
    assertThat(TraceContext.isValidTraceparent(traceparentOf(outbox))).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"req\n1", "req\r1", "req\t1", "req\u00001", "req\u20281"})
  void controlsInTheMdcDoNotReachTheOutbox(String incoming) {
    var outbox = mock(EventOutboxRepository.class);
    var producer = new KafkaEventProducer(outbox, environment());
    UUID courseId = UUID.randomUUID();
    when(outbox.findOrganizationOfCourse(courseId)).thenReturn(java.util.Optional.of(UUID.randomUUID()));
    MDC.put("requestId", incoming);
    MDC.put("traceparent", PARENT);
    try {
          producer.enqueueForCourse(
              KafkaTopics.LLM_EVENTS, "k1", "SCORE_CALCULATED", Map.of("attemptId", "a-1"), courseId);
    } finally {
      MDC.clear();
    }

    assertThat(UUID.fromString(requestIdOf(outbox))).isNotNull();
    assertThat(traceparentOf(outbox))
        .matches("00-4bf92f3577b34da6a3ce929d0e0e4736-[0-9a-f]{16}-01");
  }

  @ParameterizedTest
  @ValueSource(strings = {"intento/123", "curso:123", "req 1", "ana@alumno.edu", "petición-1"})
  void printableCorrelationIsPreservedWhenProducingScores(String incoming) {
    var outbox = mock(EventOutboxRepository.class);
    var producer = new KafkaEventProducer(outbox, environment());
    UUID courseId = UUID.randomUUID();
    when(outbox.findOrganizationOfCourse(courseId)).thenReturn(java.util.Optional.of(UUID.randomUUID()));
    MDC.put("requestId", incoming);
    MDC.put("traceparent", PARENT);
    try {
          producer.enqueueForCourse(
              KafkaTopics.LLM_EVENTS, "k1", "SCORE_CALCULATED", Map.of("attemptId", "a-1"), courseId);
    } finally {
      MDC.clear();
    }

    assertThat(requestIdOf(outbox)).isEqualTo(incoming);
    assertThat(traceparentOf(outbox))
        .matches("00-4bf92f3577b34da6a3ce929d0e0e4736-[0-9a-f]{16}-01");
  }

  @Test
  void courseEventsCarryTheirOwnerAndPlatformEventsWithoutAnOwnerAreDeadLettered() {
    var outbox = mock(EventOutboxRepository.class);
    var producer = new KafkaEventProducer(outbox, environment());
    UUID courseId = UUID.randomUUID();
    UUID organizationId = UUID.randomUUID();
    when(outbox.findOrganizationOfCourse(courseId)).thenReturn(java.util.Optional.of(organizationId));
    when(outbox.insert(any(), any(), any(), any(), any())).thenReturn(true);

    boolean inserted =
        producer.enqueueResultForCourse(
            KafkaTopics.LLM_EVENTS, "k1", "MATERIAL_INDEXING_FAILED", Map.of("version", 1), courseId);
    producer.enqueueForCourse(
        KafkaTopics.LLM_EVENTS, "k2", "SCORE_CALCULATED", Map.of("attemptId", "a-1"), courseId);
    producer.enqueue(KafkaTopics.LLM_EVENTS, "k3", "EVALUATOR_RECOVERED", Map.of());

    assertThat(inserted).isTrue();
    ArgumentCaptor<EventEnvelope> captor = ArgumentCaptor.forClass(EventEnvelope.class);
    verify(outbox, org.mockito.Mockito.times(2)).insert(captor.capture(), any(), any(), any(), any());
    assertThat(captor.getAllValues())
        .extracting(EventEnvelope::organizationId)
        .containsExactly(organizationId, organizationId);
    verify(outbox).deadLetterMissingOrganization(
        eq(KafkaTopics.LLM_EVENTS), eq("k3"), any(EventEnvelope.class));
  }

  @Test
  void aCourseEventWithoutARegisteredOrganizationGoesToDeadLetter() {
    var outbox = mock(EventOutboxRepository.class);
    var producer = new KafkaEventProducer(outbox, environment());
    UUID courseId = UUID.randomUUID();
    when(outbox.findOrganizationOfCourse(courseId)).thenReturn(java.util.Optional.empty());

    UUID eventId = producer.enqueueForCourse(
        KafkaTopics.LLM_EVENTS, "course-key", "SCORE_CALCULATED", Map.of("score", 70), courseId);

    assertThat(eventId).isNotNull();
    verify(outbox).deadLetterMissingOrganization(
        eq(KafkaTopics.LLM_EVENTS), eq("course-key"), any(EventEnvelope.class));
    org.mockito.Mockito.verify(outbox, org.mockito.Mockito.never())
        .insert(any(), any(), any(), any(), any());
  }

  private static Environment environment() {
    var environment = mock(Environment.class);
    when(environment.getProperty("llm.kafka.producer", KafkaEventProducer.DEFAULT_PRODUCER))
        .thenReturn(KafkaEventProducer.DEFAULT_PRODUCER);
    return environment;
  }

  private static String requestIdOf(EventOutboxRepository outbox) {
    ArgumentCaptor<String> requestId = ArgumentCaptor.forClass(String.class);
    verify(outbox)
        .insert(
            any(EventEnvelope.class),
            eq(KafkaTopics.LLM_EVENTS),
            eq("k1"),
            requestId.capture(),
            any());
    return requestId.getValue();
  }

  private static String traceparentOf(EventOutboxRepository outbox) {
    ArgumentCaptor<String> traceparent = ArgumentCaptor.forClass(String.class);
    verify(outbox)
        .insert(
            any(EventEnvelope.class),
            eq(KafkaTopics.LLM_EVENTS),
            eq("k1"),
            any(),
            traceparent.capture());
    return traceparent.getValue();
  }
}
