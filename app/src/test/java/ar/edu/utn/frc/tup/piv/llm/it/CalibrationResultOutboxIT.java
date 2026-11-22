package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort.Failure;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort.Result;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationResultPublisher;
import ar.edu.utn.frc.tup.piv.llm.application.service.CorrelationFactory;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.yaml.snakeyaml.Yaml;

/** Verifica que el resultado PAR-14 de una corrida se escriba en el outbox dentro
 * de la misma transacción del cierre de la corrida y se revierta con ella. */
class CalibrationResultOutboxIT extends AbstractIntegrationIT {
  private static final String TRACEPARENT =
      "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
  private static final String APPROVED = CalibrationResultEventPort.APPROVED;
  private static final String OUT_OF_TOLERANCE = CalibrationResultEventPort.OUT_OF_TOLERANCE;

  @Autowired
  private CalibrationResultEventPort eventPort;

  @Autowired
  private PlatformTransactionManager transactionManager;

  private final List<String> courses = new ArrayList<>();

  @AfterEach
  void cleanupOutboxRows() {
    for (String course : courses) {
      jdbc.update("delete from llm.event_outbox where message_key = ?", course);
    }
  }

  @Test
  void adapterRejectsEmissionWithoutACallerTransaction() {
    Result event = result(newCourse(), true, "2.4");

    assertThatThrownBy(() -> eventPort.publish(event, new Correlation("req-it", TRACEPARENT)))
        .isInstanceOf(IllegalTransactionStateException.class);
    assertThat(countByEvent(event.eventId())).isZero();
  }

  @Test
  void rollbackRemovesTheResultEventFromTheOutbox() {
    Result event = result(newCourse(), true, "2.4");

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              assertThat(eventPort.publish(event, new Correlation("req-it", TRACEPARENT)))
                  .isTrue();
              status.setRollbackOnly();
            });

    assertThat(countByEvent(event.eventId())).isZero();
  }

  @Test
  void redeliveringTheSameResultEventIsIdempotent() {
    Result event = result(newCourse(), false, "12.5");

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              assertThat(eventPort.publish(event, new Correlation("req-retry", TRACEPARENT)))
                  .isTrue();
              assertThat(eventPort.publish(event, new Correlation("req-retry", TRACEPARENT)))
                  .isFalse();
            });

    assertThat(countByEvent(event.eventId())).isEqualTo(1);
  }

  @Test
  void approvedAndOutOfTolerancePersistSnakeCasePayloadsMatchingAsyncApi() {
    UUID course = newCourse();
    Result approved = result(course, true, "2.4");
    Result outOfTolerance = result(course, false, "12.5");

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              assertThat(eventPort.publish(approved, new Correlation("req-contract", TRACEPARENT)))
                  .isTrue();
              assertThat(
                      eventPort.publish(outOfTolerance, new Correlation("req-contract", TRACEPARENT)))
                  .isTrue();
            });

    Map<String, Object> approvedRow = outboxRow(approved.eventId());
    assertThat(approvedRow.get("event_type")).isEqualTo(APPROVED);
    assertThat(approvedRow.get("payload").toString())
        .contains("calibration_run_id", "course_id", "deviation_metric", "dimension_deviations",
            "occurred_at")
        .doesNotContain("calibrationRunId", "courseId", "deviationMetric");
    assertPayloadMatchesAsyncApi(approvedRow, "CalibrationResultEvent");

    Map<String, Object> outRow = outboxRow(outOfTolerance.eventId());
    assertThat(outRow.get("event_type")).isEqualTo(OUT_OF_TOLERANCE);
    assertPayloadMatchesAsyncApi(outRow, "CalibrationResultEvent");
  }

  @Test
  void runFailedPersistsASnakeCasePayloadMatchingAsyncApiAndIsIdempotent() {
    UUID course = newCourse();
    UUID runId = UUID.randomUUID();
    UUID eventId = CalibrationResultEventPort.eventId(runId, CalibrationResultEventPort.RUN_FAILED);
    Failure failure = new Failure(eventId, course, runId, "PROVIDER_RATE_LIMIT",
        OffsetDateTime.parse("2026-10-17T12:00:00Z"));

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              assertThat(eventPort.publishFailure(failure, new Correlation("req-fail", TRACEPARENT)))
                  .isTrue();
              assertThat(eventPort.publishFailure(failure, new Correlation("req-fail", TRACEPARENT)))
                  .isFalse();
            });

    Map<String, Object> row = outboxRow(eventId);
    assertThat(row.get("event_type")).isEqualTo(CalibrationResultEventPort.RUN_FAILED);
    assertThat(row.get("message_key")).isEqualTo(course.toString());
    assertThat(row.get("payload").toString())
        .contains("\"calibration_run_id\": \"" + runId + "\"", "course_id", "reason", "failed_at",
            "PROVIDER_RATE_LIMIT")
        // Mismo nombre que en CALIBRATION_APPROVED/OUT_OF_TOLERANCE para la misma corrida.
        .doesNotContain("\"run_id\"", "runId", "failedAt");
    assertPayloadMatchesAsyncApi(row, "CalibrationRunFailedEvent");
    assertThat(countByEvent(eventId)).isEqualTo(1);
  }

  @Test
  void publisherClosesTheRunAndEmitsInTheCallerTransaction() {
    UUID course = newCourse();
    UUID runId = UUID.randomUUID();
    CalibrationRunExecutionPort runs = mock(CalibrationRunExecutionPort.class);
    CalibrationResultPublisher publisher =
        new CalibrationResultPublisher(runs, eventPort, new CorrelationFactory());
    CalibrationMetrics.Result metrics = new CalibrationMetrics.Result(new BigDecimal("2.4000"), 3, BigDecimal.ZERO, true);
    Map<String, BigDecimal> deviations = Map.of("clarity", new BigDecimal("1.2"));
    when(runs.finish(runId, true, new BigDecimal("2.4000"), 3)).thenReturn(true);

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> publisher.completeAndPublish(runId, course, metrics, deviations));

    verify(runs).finish(runId, true, new BigDecimal("2.4000"), 3);
    UUID eventId = CalibrationResultEventPort.eventId(runId, APPROVED);
    Map<String, Object> row = outboxRow(eventId);
    assertThat(row.get("event_type")).isEqualTo(APPROVED);
    assertThat(row.get("message_key")).isEqualTo(course.toString());
    assertThat(row.get("payload").toString())
        .contains("deviation_metric", "dimension_deviations", "clarity");
  }

  private UUID newCourse() {
    UUID course = UUID.randomUUID();
    courses.add(course.toString());
    return course;
  }

  private Result result(UUID course, boolean passed, String deviation) {
    UUID runId = UUID.randomUUID();
    return new Result(
        CalibrationResultEventPort.eventId(runId, passed ? APPROVED : OUT_OF_TOLERANCE),
        course, runId, passed, new BigDecimal(deviation),
        Map.of("clarity", new BigDecimal("1.2"), "correctness", new BigDecimal("9.0")),
        OffsetDateTime.parse("2026-10-15T18:00:00Z"));
  }

  private int countByEvent(UUID eventId) {
    return jdbc.queryForObject(
        "select count(*) from llm.event_outbox where event_id = ?", Integer.class, eventId);
  }

  private Map<String, Object> outboxRow(UUID eventId) {
    return jdbc.queryForMap(
        "select event_id, event_type, producer, topic, message_key, payload::text as payload"
            + " from llm.event_outbox where event_id = ?",
        eventId);
  }

  @SuppressWarnings("unchecked")
  private void assertPayloadMatchesAsyncApi(Map<String, Object> row, String schemaName) {
    Path contract = Path.of("../docs/contracts/llm-service.asyncapi.yaml");
    if (!Files.exists(contract)) {
      contract = Path.of("docs/contracts/llm-service.asyncapi.yaml");
    }
    Map<String, Object> document;
    try (var input = Files.newInputStream(contract)) {
      document = new Yaml().load(input);
    } catch (java.io.IOException exception) {
      throw new IllegalStateException("Cannot read AsyncAPI contract", exception);
    }
    Map<String, Object> components = (Map<String, Object>) document.get("components");
    Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
    Map<String, Object> eventSchema = (Map<String, Object>) schemas.get(schemaName);
    List<Map<String, Object>> allOf = (List<Map<String, Object>>) eventSchema.get("allOf");
    Map<String, Object> eventObject = allOf.stream()
        .filter(part -> part.containsKey("properties"))
        .findFirst()
        .orElseThrow();
    Map<String, Object> eventProperties = (Map<String, Object>) eventObject.get("properties");
    Map<String, Object> payloadSchema = (Map<String, Object>) eventProperties.get("payload");
    Map<String, Object> payloadProperties = (Map<String, Object>) payloadSchema.get("properties");
    List<String> required = (List<String>) payloadSchema.get("required");
    com.fasterxml.jackson.databind.JsonNode payload;
    try {
      payload = json.readTree(row.get("payload").toString());
    } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
      throw new IllegalStateException("Postgres outbox payload is not JSON", exception);
    }

    List<String> actualFields = new ArrayList<>();
    payload.fieldNames().forEachRemaining(actualFields::add);
    assertThat(actualFields).containsAll(required);
    actualFields.forEach(field -> {
      assertThat(payloadProperties).containsKey(field);
      Map<String, Object> fieldSchema = (Map<String, Object>) payloadProperties.get(field);
      assertJsonValueMatchesSchema(payload.get(field), fieldSchema, field);
    });
    assertEventTypeMatches(eventProperties, (String) row.get("event_type"));
    assertThat(row.get("topic")).isEqualTo("llm.events");
    assertThat(row.get("producer")).isEqualTo("tema-07-llm-service");
  }

  @SuppressWarnings("unchecked")
  private void assertEventTypeMatches(Map<String, Object> eventProperties, String actual) {
    Map<String, Object> declared = (Map<String, Object>) eventProperties.get("event_type");
    if (declared.containsKey("const")) {
      assertThat(actual).isEqualTo(declared.get("const"));
    } else {
      assertThat((List<Object>) declared.get("enum")).contains(actual);
    }
  }

  @SuppressWarnings("unchecked")
  private void assertJsonValueMatchesSchema(
      com.fasterxml.jackson.databind.JsonNode value, Map<String, Object> schema, String field) {
    Object declaredType = schema.get("type");
    List<String> types = declaredType instanceof List<?> values
        ? values.stream().map(Object::toString).toList()
        : List.of(declaredType.toString());
    String actualType = value.isNull() ? "null"
        : value.isTextual() ? "string"
        : value.isNumber() ? "number"
        : value.isBoolean() ? "boolean"
        : value.isArray() ? "array" : "object";
    assertThat(types).as("schema type for %s", field).contains(actualType);
    if (value.isTextual() && "uuid".equals(schema.get("format"))) {
      assertThatCode(() -> UUID.fromString(value.textValue())).doesNotThrowAnyException();
    }
    if (value.isTextual() && "date-time".equals(schema.get("format"))) {
      assertThatCode(() -> OffsetDateTime.parse(value.textValue())).doesNotThrowAnyException();
    }
    if (schema.containsKey("enum")) {
      assertThat((List<Object>) schema.get("enum")).contains(value.textValue());
    }
  }
}
