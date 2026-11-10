package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.it.AbstractIntegrationIT;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.KafkaConsumedEventsRepository;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.scheduling.TaskScheduler;

/**
 * Cubre los criterios de aceptación de LLM-EP01-H07 sobre un broker Kafka embebido:
 *
 * <ul>
 *   <li>CA1: {@link KafkaEventProducer} + {@link EventOutboxRelay} publican con eventId, eventType
 *       y correlación (traceparent/X-Request-Id) como headers, y eventVersion en el envelope.
 *   <li>CA2/CA3: {@link KafkaConsumedEventsRepository} reserva el eventId antes de procesar y
 *       reconoce duplicados sin repetir el efecto.
 *   <li>CA4: un mensaje sin eventId (o malformado) queda en la tabla {@code event_dead_letter} (no
 *       hay tópico {@code .dlt}: los grupos no pueden crear tópicos) y no bloquea el consumo de los
 *       eventos siguientes.
 *   <li>Un {@code ATTEMPT_CLOSED} válido se evalúa contra el evaluador {@code fake} sembrado y su
 *       {@code SCORE_CALCULATED} sale por {@code llm.events}, con el intento como key.
 * </ul>
 */
@SpringBootTest(
    properties = {
      "llm.credentials.master-key=MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE=",
      "app.jwks-refresh-ms=3600000",
      "llm.kafka.enabled=true",
      "llm.kafka.outbox-poll-ms=200",
      "spring.task.scheduling.enabled=true",
      "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
      // Este IT declara sus propias properties y reemplaza las de AbstractIntegrationIT: hay que
      // repetir el espaciado de los workers de fondo. Si no, su worker de ingesta RAG (y el de
      // moderación) arrancan con el default y, como comparten el PostgreSQL de los ITs, le roban y
      // fallan los jobs a otros (p. ej. RagMaterialVersionsEndpointIT).
      "llm.rag.worker-delay-ms=3600000",
      "llm.rag.worker-initial-delay-ms=3600000",
      "llm.moderation.queue.poll-delay-ms=3600000",
      "llm.moderation.policy.refresh-enabled=false",
      "llm.shadow.enabled=false",
      "llm.shadow.dispatch-delay-ms=3600000",
      "llm.calibrations.dispatch-delay-ms=3600000",
      "llm.evaluations.resume-delay-ms=3600000",
      "llm.evaluation.deferred-retry.delay-ms=3600000",
      "llm.evaluation.deferred-retry.initial-delay-ms=3600000"
    })
@EmbeddedKafka(
    partitions = 1,
    topics = KafkaTopics.LLM_EVENTS)
class EventOutboxKafkaFlowIT extends AbstractIntegrationIT {
  private static final String PARENT_TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
  private static final String PARENT_TRACEPARENT = "00-" + PARENT_TRACE_ID + "-00f067aa0ba902b7-01";


  @Autowired private KafkaEventProducer kafkaEventProducer;
  @Autowired private KafkaConsumedEventsRepository consumedEventsRepository;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private EmbeddedKafkaBroker embeddedKafkaBroker;
  @Autowired private TaskScheduler defaultScheduler;
  @Autowired @Qualifier("outboxTaskScheduler") private TaskScheduler outboxScheduler;

  private KafkaConsumer<String, String> testConsumer;
  private KafkaProducer<String, String> testProducer;

  @BeforeEach
  void setUpClients() {
    Map<String, Object> consumerProps =
        KafkaTestUtils.consumerProps(
            "test-group-" + UUID.randomUUID(), "true", embeddedKafkaBroker);
    consumerProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
    consumerProps.put(
        ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
        org.apache.kafka.common.serialization.StringDeserializer.class);
    testConsumer = new KafkaConsumer<>(consumerProps);

    Map<String, Object> producerProps = KafkaTestUtils.producerProps(embeddedKafkaBroker);
    producerProps.put(
        org.apache.kafka.clients.producer.ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
        org.apache.kafka.common.serialization.StringSerializer.class);
    testProducer = new KafkaProducer<>(producerProps);
  }

  @AfterEach
  void tearDownClients() {
    testConsumer.close();
    testProducer.close();
    // event_outbox y kafka_consumed_events son append-only (triggers de V1/V35/V36); cada test usa
    // UUID.randomUUID() para no colisionar entre corridas, así que no hace falta (ni se puede)
    // limpiarlas acá.
  }

  @Test
  void producesEnvelopeWithCorrelationHeadersOnLlmEventsTopic() {
    assertThat(outboxScheduler).isNotSameAs(defaultScheduler);
    MDC.put("requestId", "req-h07-1");
    MDC.put("traceparent", PARENT_TRACEPARENT);
    UUID eventId;
    try {
      eventId =
          kafkaEventProducer.enqueue(
              KafkaTopics.LLM_EVENTS,
              "attempt-h07",
              "SCORE_CALCULATED",
              Map.of("attempt_id", "attempt-h07", "score", 77));
    } finally {
      MDC.clear();
    }

    testConsumer.subscribe(java.util.List.of(KafkaTopics.LLM_EVENTS));
    ConsumerRecord<String, String> record = pollUntilFound(testConsumer, eventId.toString());

    assertThat(record.key()).isEqualTo("attempt-h07");
    assertThat(record.value()).contains("attempt_id").contains("attempt-h07");
    // El cuerpo es el envelope completo del estándar; el payload va anidado, no solo.
    assertThat(record.value())
        .contains("\"event_id\":\"" + eventId + "\"")
        .contains("\"event_type\":\"SCORE_CALCULATED\"")
        .contains("\"timestamp\"")
        .contains("\"producer\"")
        .contains("\"payload\":{");
    assertThat(headerValue(record, "eventId")).isEqualTo(eventId.toString());
    assertThat(headerValue(record, "eventType")).isEqualTo("SCORE_CALCULATED");
    assertThat(record.value()).contains("\"event_version\":1");
    assertThat(record.headers().lastHeader("eventVersion"))
        .as("eventVersion va en el body, no como header")
        .isNull();
    assertThat(headerValue(record, "traceparent"))
        .matches("00-" + PARENT_TRACE_ID + "-[0-9a-f]{16}-01");
    assertThat(headerValue(record, "X-Request-Id")).isEqualTo("req-h07-1");

    waitUntil(
        () -> {
          Integer publishedCount =
              jdbc.queryForObject(
                  "select count(*) from llm.event_outbox where event_id = ? and published_at is not"
                      + " null",
                  Integer.class,
                  eventId);
          return publishedCount != null && publishedCount == 1;
        });
  }

  @Test
  void ownEventPublishedByTheRelayIsIgnoredWithoutDeadLettering() {
    UUID eventId =
        kafkaEventProducer.enqueue(
            KafkaTopics.LLM_EVENTS,
            "attempt-" + UUID.randomUUID(),
            "SCORE_CALCULATED",
            Map.of("attempt_id", UUID.randomUUID().toString()));

    testConsumer.subscribe(java.util.List.of(KafkaTopics.LLM_EVENTS));
    pollUntilFound(testConsumer, eventId.toString());

    waitUntil(
        () -> {
          Integer published =
              jdbc.queryForObject(
                  "select count(*) from llm.event_outbox where event_id = ? and published_at is not null",
                  Integer.class,
                  eventId);
          return published != null && published == 1;
        });
    assertNoDeadLetterFor(eventId.toString());
  }

  @Test
  void consumerDeduplicatesReprocessedEventId() {
    UUID eventId = UUID.randomUUID();

    boolean firstReservation =
        consumedEventsRepository.tryReserve(
            eventId, KafkaTopics.LLM_EVENTS, "ATTEMPT_CLOSED", "tema-07-llm-service-group");
    boolean secondReservation =
        consumedEventsRepository.tryReserve(
            eventId, KafkaTopics.LLM_EVENTS, "ATTEMPT_CLOSED", "tema-07-llm-service-group");

    assertThat(firstReservation).isTrue();
    assertThat(secondReservation).isFalse();

    Integer rows =
        jdbc.queryForObject(
            "select count(*) from llm.kafka_consumed_events where event_id = ?",
            Integer.class,
            eventId);
    assertThat(rows).isEqualTo(1);
  }

  @Test
  void malformedEventWithoutEventIdIsRoutedToDeadLetterAndDoesNotBlockNextEvents() {
    String marker = UUID.randomUUID().toString();
    testProducer.send(
        new ProducerRecord<>(KafkaTopics.LLM_EVENTS, marker, "{\"" + marker + "\":true}"));
    testProducer.flush();

    waitUntil(
        () -> {
          Integer rows =
              jdbc.queryForObject(
                  "select count(*) from llm.event_dead_letter where source_topic = ? and"
                      + " message_key = ? and raw_value is null and reason = ?",
                  Integer.class,
                  KafkaTopics.LLM_EVENTS,
                  marker,
                  "Evento sin event_id");
          return rows != null && rows == 1;
        });

    // El próximo evento bien formado en el mismo topic se sigue consumiendo sin bloqueo (CA4).
    UUID nextEventId = UUID.randomUUID();
    String wellFormed =
        "{\"event_id\":\""
            + nextEventId
            + "\",\"event_type\":\"ATTEMPT_CLOSED\",\"event_version\":1,"
            + "\"timestamp\":\"2026-09-20T15:00:00Z\",\"producer\":\"tema-05-practice-service\","
            + "\"payload\":{}}";
    testProducer.send(
        withCorrelation(
            new ProducerRecord<>(KafkaTopics.LLM_EVENTS, "curso-x", wellFormed), "req-dlt-next"));
    testProducer.flush();

    waitUntil(
        () -> {
          Integer rows =
              jdbc.queryForObject(
                  "select count(*) from llm.kafka_consumed_events where event_id = ?",
                  Integer.class,
                  nextEventId);
          return rows != null && rows == 1;
        });
  }

  @Test
  void aClosedAttemptIsEvaluatedByTheFakeAndItsScoreIsPublishedInEvaluationEvents() {
    UUID attemptId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    // El curso y el evento son de la organización de test: el consumidor confirma al dueño antes de escribir.
    ownCourse(cohortId);
    seedPassedCalibration(challengeId);
    String attemptClosed =
        "{\"event_id\":\""
            + UUID.randomUUID()
            + "\",\"event_type\":\"ATTEMPT_CLOSED\",\"event_version\":1,"
            + "\"organization_id\":\"" + ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID + "\","
            + "\"timestamp\":\"2026-09-20T15:00:00Z\",\"producer\":\"tema-05-practice-service\","
            + "\"payload\":{\"attempt_id\":\""
            + attemptId
            + "\",\"course_cohort_id\":\""
            + cohortId
            + "\",\"learner_id\":\""
            + UUID.randomUUID()
            + "\",\"challenge_id\":\""
            + challengeId
            + "\",\"transcript\":[{\"role\":\"student\",\"content\":\"no entiendo mi"
            + " recursión\"}]}}";
    String requestId = "req-attempt-" + attemptId;
    testProducer.send(
        withCorrelation(
            new ProducerRecord<>(KafkaTopics.LLM_EVENTS, cohortId.toString(), attemptClosed),
            requestId));
    testProducer.flush();

    testConsumer.subscribe(java.util.List.of(KafkaTopics.LLM_EVENTS));
    ConsumerRecord<String, String> score = pollUntilScoreOf(testConsumer, attemptId.toString());

    assertThat(score.key()).isEqualTo(attemptId.toString());
    assertThat(headerValue(score, "eventType")).isEqualTo("SCORE_CALCULATED");
    // La correlación del ATTEMPT_CLOSED llega al SCORE_*: mismo X-Request-Id y mismo trace-id.
    assertThat(headerValue(score, "X-Request-Id")).isEqualTo(requestId);
    assertThat(headerValue(score, "traceparent"))
        .matches("00-" + PARENT_TRACE_ID + "-[0-9a-f]{16}-01")
        .isNotEqualTo(PARENT_TRACEPARENT);
    assertThat(score.value())
        .contains(attemptId.toString())
        .contains("\"score\"")
        .contains("fake-evaluator-v1");
    assertThat(score.value())
        .contains("\"event_type\":\"SCORE_CALCULATED\"")
        .contains("\"payload\":{");
  }

  @Test
  void anAttemptClosedWithoutCorrelationHeadersGoesToDeadLetterWithoutBeingReserved() {
    UUID eventId = UUID.randomUUID();
    String attemptClosed =
        "{\"event_id\":\""
            + eventId
            + "\",\"event_type\":\"ATTEMPT_CLOSED\",\"event_version\":1,"
            + "\"timestamp\":\"2026-09-20T15:00:00Z\",\"producer\":\"tema-05-practice-service\","
            + "\"payload\":{}}";
    testProducer.send(new ProducerRecord<>(KafkaTopics.LLM_EVENTS, "curso-x", attemptClosed));
    testProducer.flush();

    waitUntil(
        () -> {
          Integer rows =
              jdbc.queryForObject(
                  "select count(*) from llm.event_dead_letter where payload ->> 'event_id' = ?"
                      + " and raw_value is null and reason like ?",
                  Integer.class,
                  eventId.toString(),
                  "header traceparent%");
          return rows != null && rows == 1;
        });
    Integer reserved =
        jdbc.queryForObject(
            "select count(*) from llm.kafka_consumed_events where event_id = ?",
            Integer.class,
            eventId);
    assertThat(reserved).isZero();
  }

  /** Inserta el mínimo de filas necesarias para que {@code hasValidCalibration} devuelva
   * {@code true} para el {@code challengeId} dado. */
  private void seedPassedCalibration(UUID challengeId) {
    UUID courseId = UUID.randomUUID();
    UUID adapterId = UUID.randomUUID();
    UUID depId = UUID.randomUUID();
    UUID rubricFamilyId = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    UUID goldenFamilyId = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    jdbc.update(
        "insert into llm.model_adapters (id, provider, created_by_user_id) values (?,?,?)",
        adapterId, "cal-" + adapterId, TEACHER);
    jdbc.update(
        "insert into llm.model_deployments (id, adapter_id, model_id, model_version,"
            + " provider_key) values (?, ?, 'cal-model', 'v1', 'fake')",
        depId, adapterId);
    jdbc.update(
        "insert into llm.rubric_families (id, scope, name, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        rubricFamilyId, "cal-rubric-" + rubricFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, state,"
            + " created_by_user_id, name, published_at) values (?,?,1,'PUBLISHED',?,?,now())",
        rubricId, rubricFamilyId, TEACHER, "Cal rubric");
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, name, next_version, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, 1, ?, 'a0000000-0000-4000-8000-000000000001')",
        goldenFamilyId, "cal-golden-" + goldenFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state,"
            + " created_by_user_id, published_at) values (?,?,1,'PUBLISHED',?,now())",
        goldenId, goldenFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.calibration_runs (id, course_id, rubric_version_id,"
            + " golden_set_version_id, model_deployment_id, state, reason, created_by_user_id,"
            + " finished_at) values (?,?,?,?,?,'PASSED','MANUAL',?,now())",
        runId, courseId, rubricId, goldenId, depId, TEACHER);
    jdbc.update(
        "insert into llm.active_calibrations (course_id, calibration_run_id,"
            + " activated_by_user_id) values (?,?,?)",
        courseId, runId, TEACHER);
    jdbc.update(
        "insert into llm.challenge_calibration_assignments (challenge_id, course_id,"
            + " calibration_run_id) values (?,?,?)",
        challengeId, courseId, runId);
  }

  private static ProducerRecord<String, String> withCorrelation(
      ProducerRecord<String, String> record, String requestId) {
    record.headers().add("traceparent", PARENT_TRACEPARENT.getBytes(StandardCharsets.UTF_8));
    record.headers().add("X-Request-Id", requestId.getBytes(StandardCharsets.UTF_8));
    return record;
  }

  private void waitUntil(java.util.function.BooleanSupplier condition) {
    long deadline = System.currentTimeMillis() + 10_000;
    while (System.currentTimeMillis() < deadline) {
      if (condition.getAsBoolean()) {
        return;
      }
      try {
        Thread.sleep(200);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new AssertionError(e);
      }
    }
    throw new AssertionError("La condición esperada no se cumplió a tiempo");
  }

  private void assertNoDeadLetterFor(String eventId) {
    for (int attempt = 0; attempt < 5; attempt++) {
      Integer rows =
          jdbc.queryForObject(
              "select count(*) from llm.event_dead_letter where payload ->> 'event_id' = ?",
              Integer.class,
              eventId);
      assertThat(rows).isZero();
      try {
        Thread.sleep(200);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        throw new AssertionError(interrupted);
      }
    }
  }

  private ConsumerRecord<String, String> pollUntilFound(
      KafkaConsumer<String, String> consumer, String eventId) {
    long deadline = System.currentTimeMillis() + 10_000;
    while (System.currentTimeMillis() < deadline) {
      ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(500));
      for (ConsumerRecord<String, String> record : records) {
        if (headerValue(record, "eventId") != null
            && headerValue(record, "eventId").equals(eventId)) {
          return record;
        }
      }
    }
    throw new AssertionError("No se encontró el evento " + eventId + " en el topic");
  }

  /** llm.events también lleva el ATTEMPT_CLOSED de entrada: se busca el score del intento. */
  private ConsumerRecord<String, String> pollUntilScoreOf(
      KafkaConsumer<String, String> consumer, String attemptId) {
    long deadline = System.currentTimeMillis() + 10_000;
    while (System.currentTimeMillis() < deadline) {
      ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(500));
      for (ConsumerRecord<String, String> record : records) {
        if ("SCORE_CALCULATED".equals(headerValue(record, "eventType"))
            && record.value().contains(attemptId)) {
          return record;
        }
      }
    }
    throw new AssertionError("No llegó el SCORE_CALCULATED del intento " + attemptId);
  }

  private String headerValue(ConsumerRecord<String, String> record, String header) {
    org.apache.kafka.common.header.Header h = record.headers().lastHeader(header);
    return h == null ? null : new String(h.value(), java.nio.charset.StandardCharsets.UTF_8);
  }
}
