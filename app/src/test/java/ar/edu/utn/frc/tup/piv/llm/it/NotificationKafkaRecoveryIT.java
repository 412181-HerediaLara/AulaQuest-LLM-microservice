package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RecipientDirectoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;

/** Exercises durable Kafka retry beyond Spring Kafka's default retry budget. */
@SpringBootTest(properties = {
    "llm.credentials.master-key=MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE=",
    "llm.scheduling.enabled=false",
    "spring.task.scheduling.enabled=false",
    "app.jwks-refresh-ms=3600000",
    "llm.evaluations.resume-delay-ms=3600000",
    "llm.evaluation.deferred-retry.delay-ms=3600000",
    "llm.evaluation.deferred-retry.initial-delay-ms=3600000",
    "llm.shadow.enabled=false",
    "llm.shadow.dispatch-delay-ms=3600000",
    "llm.rag.worker-delay-ms=3600000",
    "llm.rag.worker-initial-delay-ms=3600000",
    "llm.moderation.policy.refresh-enabled=false",
    "llm.provider.fake.enabled=true",
    "llm.consumption.async-persist=false",
    "llm.kafka.enabled=true",
    "llm.notifications.enabled=true",
    "llm.notifications.retry-backoff-ms=10",
    "llm.notifications.recipients-path=/api/users/recipients",
    "llm.notifications.recipients-service-token=test-token",
    "llm.calibrations.dispatch-delay-ms=3600000",
    "llm.moderation.queue.poll-delay-ms=3600000",
    "llm.kafka.outbox-poll-ms=3600000",
    "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"
})
@EmbeddedKafka(partitions = 1, topics = {"llm.events", "practice-events", "moderation-events"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NotificationKafkaRecoveryIT extends AbstractIntegrationIT {

  private static final int TRANSIENT_FAILURES = 12;
  private static final Duration WAIT_TIMEOUT = Duration.ofSeconds(30);
  private static final long POLL_INTERVAL_MS = 25L;

  @MockitoBean
  private RecipientDirectoryPort recipients;

  @org.springframework.beans.factory.annotation.Autowired
  private EmbeddedKafkaBroker broker;

  /** Registro de listeners: los de notificaciones leen {@code llm.events} desde
   * {@code latest} (LLM-004), así que hay que esperar su asignación antes de producir. */
  @org.springframework.beans.factory.annotation.Autowired
  private org.springframework.kafka.config.KafkaListenerEndpointRegistry listenerRegistry;

  @org.junit.jupiter.api.BeforeEach
  void waitForTheLlmEventsListenersToBeAssigned() {
    for (org.springframework.kafka.listener.MessageListenerContainer container
        : listenerRegistry.getListenerContainers()) {
      String[] topics = container.getContainerProperties().getTopics();
      if (container.isRunning() && topics != null
          && java.util.Arrays.asList(topics).contains(KafkaTopics.LLM_EVENTS)) {
        org.springframework.kafka.test.utils.ContainerTestUtils.waitForAssignment(container, 1);
      }
    }
  }

  @Test
  void transientDirectoryFailuresRemainRetryableUntilOutboxCommit() throws Exception {
    UUID eventId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    UUID incidentId = UUID.randomUUID();
    UUID adminId = UUID.randomUUID();
    seedAffectedIncident(incidentId, cohortId);
    AtomicInteger adminAttempts = new AtomicInteger();
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any(Correlation.class)))
        .thenAnswer(invocation -> {
          if (adminAttempts.incrementAndGet() <= TRANSIENT_FAILURES) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "DIRECTORY_TRANSIENT");
          }
          return List.of(adminId);
        });
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any(Correlation.class)))
        .thenReturn(List.of());

    sendRaw(cohortId, validUnavailable(eventId, cohortId, incidentId));

    Integer rows = awaitOutboxCount(incidentId);
    assertThat(rows).isEqualTo(1);
    assertThat(adminAttempts.get()).isGreaterThan(TRANSIENT_FAILURES);
    assertThat(jdbc.queryForObject(
        "select payload->>'recipientId' from llm.event_outbox"
            + " where payload->>'sourceEventId' = ?",
        String.class, incidentId.toString())).isEqualTo(adminId.toString());
  }

  @Test
  void duplicateKafkaDeliveryKeepsOneRequestPerRecipient() throws Exception {
    UUID eventId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    UUID incidentId = UUID.randomUUID();
    UUID adminId = UUID.randomUUID();
    seedAffectedIncident(incidentId, cohortId);
    AtomicInteger adminCalls = new AtomicInteger();
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any(Correlation.class)))
        .thenAnswer(invocation -> {
          adminCalls.incrementAndGet();
          return List.of(adminId);
        });
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any(Correlation.class)))
        .thenReturn(List.of());
    String raw = validUnavailable(eventId, cohortId, incidentId);

    sendRaw(cohortId, raw);
    assertThat(awaitOutboxCount(incidentId)).isEqualTo(1);
    sendRaw(cohortId, raw);
    awaitAttempts(adminCalls, 2);

    assertThat(outboxCount(incidentId)).isEqualTo(1);
  }

  @Test
  void invalidIncidentGoesToBlindDeadLetterAndDoesNotBlockNextEvent() throws Exception {
    UUID cohortId = UUID.randomUUID();
    UUID validEventId = UUID.randomUUID();
    UUID incidentId = UUID.randomUUID();
    UUID adminId = UUID.randomUUID();
    seedAffectedIncident(incidentId, cohortId);
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any(Correlation.class)))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any(Correlation.class)))
        .thenReturn(List.of());
    String invalid = json.writeValueAsString(Map.of(
        "event_id", UUID.randomUUID().toString(),
        "event_type", KafkaTopics.EVALUATOR_UNAVAILABLE,
        "payload", Map.of("course_cohort_id", cohortId.toString())));

    sendRaw(cohortId, invalid);
    sendRaw(cohortId, validUnavailable(validEventId, cohortId, incidentId));

    assertThat(awaitOutboxCount(incidentId)).isEqualTo(1);
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.event_dead_letter"
            + " where source_topic = ? and message_key = ? and reason = ?",
        Integer.class, KafkaTopics.LLM_EVENTS, cohortId.toString(),
        "INCIDENT_PAYLOAD_INVALID")).isEqualTo(1);
    assertThat(jdbc.queryForObject(
        "select raw_value from llm.event_dead_letter"
            + " where source_topic = ? and message_key = ? and reason = ?",
        String.class, KafkaTopics.LLM_EVENTS, cohortId.toString(),
        "INCIDENT_PAYLOAD_INVALID")).isEqualTo(invalid);
  }

  @Test
  void recoveryNotifiesAllCohortsRetainedForIncident() throws Exception {
    UUID eventId = UUID.randomUUID();
    UUID incidentId = UUID.randomUUID();
    UUID firstCohort = UUID.randomUUID();
    UUID lastCohort = UUID.randomUUID();
    UUID adminId = UUID.randomUUID();
    jdbc.update("""
        insert into llm.evaluator_incidents (organization_id, id, reason_code, status, resolved_at)
        values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, ?, 'RESOLVED', now())
        """,
        incidentId, "MODEL_UNAVAILABLE");
    for (UUID cohortId : List.of(firstCohort, lastCohort)) {
      jdbc.update("""
          insert into llm.deferred_evaluations
            (attempt_id, course_cohort_id, learner_id, transcript, state, incident_id, last_reason, organization_id)
          values (?, ?, ?, null, 'COMPLETED', ?, 'MODEL_UNAVAILABLE',
                  'a0000000-0000-4000-8000-000000000001'::uuid)
          """, UUID.randomUUID(), cohortId, UUID.randomUUID(), incidentId);
      when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any(Correlation.class)))
          .thenReturn(List.of(adminId));
      when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any(Correlation.class)))
          .thenReturn(List.of());
    }

    sendRaw(lastCohort, json.writeValueAsString(Map.of(
        "event_id", eventId.toString(),
        "event_type", KafkaTopics.EVALUATOR_RECOVERED,
        "payload", Map.of("incident_id", incidentId.toString(),
            "course_cohort_id", lastCohort.toString()))));

    assertThat(awaitOutboxCount(incidentId, 2)).isEqualTo(2);
    assertThat(jdbc.queryForList("""
        select payload->>'courseCohortId' from llm.event_outbox
        where payload->>'sourceEventId' = ? order by payload->>'courseCohortId'
        """, String.class, incidentId.toString()))
        .containsExactlyInAnyOrder(firstCohort.toString(), lastCohort.toString());
  }

  @Test
  void foreignCohortIsDeadLetteredWithoutRequestingNotification() throws Exception {
    UUID eventId = UUID.randomUUID();
    UUID incidentId = UUID.randomUUID();
    UUID affectedCohort = UUID.randomUUID();
    UUID foreignCohort = UUID.randomUUID();
    seedAffectedIncident(incidentId, affectedCohort);
    String raw = validUnavailable(eventId, foreignCohort, incidentId);

    sendRaw(foreignCohort, raw);

    awaitDeadLetter(foreignCohort);
    assertThat(outboxCount(incidentId)).isZero();
    assertThat(jdbc.queryForObject("""
        select raw_value from llm.event_dead_letter
        where source_topic = ? and message_key = ? and reason = ?
        """, String.class, KafkaTopics.LLM_EVENTS,
        foreignCohort.toString(), "INCIDENT_PAYLOAD_INVALID")).isEqualTo(raw);
  }

  @Test
  void retryExhaustedRequestsAdminAndTeacherNotificationsForStoredCohort() throws Exception {
    UUID eventId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    UUID attemptId = UUID.randomUUID();
    UUID adminId = UUID.randomUUID();
    UUID teacherId = UUID.randomUUID();
    jdbc.update("""
        insert into llm.deferred_evaluations
          (attempt_id, course_cohort_id, learner_id, transcript, state, last_reason, organization_id)
        values (?, ?, ?, null, 'RETRY_EXHAUSTED', 'MODEL_UNAVAILABLE',
                'a0000000-0000-4000-8000-000000000001'::uuid)
        """, attemptId, cohortId, UUID.randomUUID());
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any(Correlation.class)))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any(Correlation.class)))
        .thenReturn(List.of(teacherId));

    sendRaw(cohortId, json.writeValueAsString(Map.of(
        "event_id", eventId.toString(),
        "event_type", KafkaTopics.SCORE_DEFERRED_RETRY_EXHAUSTED,
        "payload", Map.of("attempt_id", attemptId.toString(),
            "course_cohort_id", cohortId.toString()))));

    assertThat(awaitOutboxCount(eventId, 2)).isEqualTo(2);
    assertThat(jdbc.queryForList("""
        select payload->>'recipientRole' from llm.event_outbox
        where payload->>'sourceEventId' = ?
        """, String.class, eventId.toString()))
        .containsExactlyInAnyOrder("ADMIN", "TEACHER");
  }

  private void seedAffectedIncident(UUID incidentId, UUID cohortId) {
    jdbc.update("""
        insert into llm.evaluator_incidents (organization_id, id, reason_code, status, resolved_at)
        values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, ?, 'RESOLVED', now())
        """, incidentId, "MODEL_UNAVAILABLE");
    jdbc.update("""
        insert into llm.deferred_evaluations
          (attempt_id, course_cohort_id, learner_id, transcript, state, incident_id, last_reason, organization_id)
        values (?, ?, ?, null, 'COMPLETED', ?, 'MODEL_UNAVAILABLE',
                'a0000000-0000-4000-8000-000000000001'::uuid)
        """, UUID.randomUUID(), cohortId, UUID.randomUUID(), incidentId);
  }

  private String validUnavailable(UUID eventId, UUID cohortId, UUID incidentId)
      throws com.fasterxml.jackson.core.JsonProcessingException {
    return json.writeValueAsString(Map.of(
        "event_id", eventId.toString(),
        "event_type", KafkaTopics.EVALUATOR_UNAVAILABLE,
        "payload", Map.of("incident_id", incidentId.toString(),
            "course_cohort_id", cohortId.toString())));
  }

  private void sendRaw(UUID cohortId, String raw) throws Exception {
    ProducerRecord<String, String> record =
        new ProducerRecord<>(KafkaTopics.LLM_EVENTS, cohortId.toString(), raw);
    record.headers().add("X-Request-Id", "req-recovery-it".getBytes(StandardCharsets.UTF_8));
    record.headers().add("traceparent",
        "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"
            .getBytes(StandardCharsets.UTF_8));
    Map<String, Object> properties = KafkaTestUtils.producerProps(broker);
    properties.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
        org.apache.kafka.common.serialization.StringSerializer.class);
    try (KafkaProducer<String, String> producer = new KafkaProducer<>(properties)) {
      producer.send(record).get(WAIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }
  }

  private void awaitAttempts(AtomicInteger attempts, int expected) throws InterruptedException {
    long deadline = System.nanoTime() + WAIT_TIMEOUT.toNanos();
    while (attempts.get() < expected && System.nanoTime() < deadline) {
      Thread.sleep(POLL_INTERVAL_MS);
    }
    assertThat(attempts.get()).isGreaterThanOrEqualTo(expected);
  }

  private void awaitDeadLetter(UUID cohortId) throws InterruptedException {
    long deadline = System.nanoTime() + WAIT_TIMEOUT.toNanos();
    Integer count = 0;
    while (System.nanoTime() < deadline) {
      count = jdbc.queryForObject("""
          select count(*) from llm.event_dead_letter
          where source_topic = ? and message_key = ? and reason = ?
          """, Integer.class, KafkaTopics.LLM_EVENTS,
          cohortId.toString(), "INCIDENT_PAYLOAD_INVALID");
      if (count != null && count > 0) {
        return;
      }
      Thread.sleep(POLL_INTERVAL_MS);
    }
    assertThat(count).isGreaterThan(0);
  }

  private Integer outboxCount(UUID eventId) {
    return jdbc.queryForObject(
        "select count(*) from llm.event_outbox where payload->>'sourceEventId' = ?",
        Integer.class, eventId.toString());
  }

  private Integer awaitOutboxCount(UUID eventId) throws InterruptedException {
    return awaitOutboxCount(eventId, 1);
  }

  private Integer awaitOutboxCount(UUID eventId, int expected) throws InterruptedException {
    long deadline = System.nanoTime() + WAIT_TIMEOUT.toNanos();
    Integer count = 0;
    while (System.nanoTime() < deadline) {
      count = outboxCount(eventId);
      if (count != null && count >= expected) {
        return count;
      }
      Thread.sleep(POLL_INTERVAL_MS);
    }
    return count;
  }
}
