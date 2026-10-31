package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTargets;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ChallengeCalibrationAssignmentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.Suspension;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationChallengeMigration;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationSkillsVersions;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationExpirationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationBaselinePersistence;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMigrationConfirmation;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.time.OffsetDateTime;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.yaml.snakeyaml.Yaml;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Verifica que el hecho de activación se escribe en el outbox dentro de la misma
 * transacción del cambio de estado y se revierte junto con ella (D-165). */
class CalibrationActivationOutboxIT extends AbstractIntegrationIT {
  private static final String TRACEPARENT =
      "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

  @Autowired
  private CalibrationActivationEventPort eventPort;

  @Autowired
  private PlatformTransactionManager transactionManager;

  @Autowired
  private CalibrationMigrationConfirmation confirmations;

  private final List<String> courses = new ArrayList<>();

  /** Registers the owner the platform persists before any course event. */
  private String owned(UUID course) {
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
        + " on conflict do nothing", course, TestOrganization.ID);
    return course.toString();
  }

  @AfterEach
  void cleanupOutboxRows() {
    for (String course : courses) {
      jdbc.update("delete from llm.event_outbox where message_key = ?", course);
    }
  }

  @Test
  void adapterRejectsEmissionWithoutACallerTransaction() {
    UUID course = UUID.randomUUID();
    courses.add(owned(course));
    Activation event = new Activation(
        UUID.randomUUID(), UUID.randomUUID(), course, "COURSE", UUID.randomUUID(), null, OffsetDateTime.now());

    assertThatThrownBy(() -> eventPort.activated(event, new Correlation("req-it", TRACEPARENT)))
        .isInstanceOf(IllegalTransactionStateException.class);
    assertThat(countByActivation(event.activationId())).isZero();
  }

  @Test
  void rollbackRemovesTheActivationEventFromTheOutbox() {
    UUID course = UUID.randomUUID();
    courses.add(owned(course));
    Activation event = new Activation(
        UUID.randomUUID(), UUID.randomUUID(), course, "COURSE", UUID.randomUUID(), null, OffsetDateTime.now());

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              assertThat(eventPort.activated(event, new Correlation("req-it", TRACEPARENT)))
                  .isTrue();
              status.setRollbackOnly();
            });

    assertThat(countByActivation(event.activationId())).isZero();
  }

  @Test
  void redeliveringTheSameActivationEventIsIdempotent() {
    UUID course = UUID.randomUUID();
    courses.add(owned(course));
    UUID activationId = UUID.randomUUID();
    Activation event = new Activation(
        CalibrationActivationEventPort.eventId(activationId, "CALIBRATION_ACTIVATED"),
        activationId, course, "COURSE", UUID.randomUUID(), null, OffsetDateTime.now());

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              assertThat(eventPort.activated(event, new Correlation("req-retry", TRACEPARENT)))
                  .isTrue();
              assertThat(eventPort.activated(event, new Correlation("req-retry", TRACEPARENT)))
                  .isFalse();
            });

    assertThat(countByEvent(event.eventId())).isEqualTo(1);
    assertThat(countByActivation(activationId)).isEqualTo(0);
  }

  @Test
  void activationAndSuspensionPersistDistinctDeterministicIdsAndSnakeCasePayloads() {
    UUID course = UUID.randomUUID();
    courses.add(owned(course));
    UUID activationId = UUID.randomUUID();
    OffsetDateTime occurredAt = OffsetDateTime.parse("2026-10-13T10:00:00Z");
    Activation activation = new Activation(
        CalibrationActivationEventPort.eventId(activationId, "CALIBRATION_ACTIVATED"),
        activationId, course, "COURSE", UUID.randomUUID(), null, occurredAt);
    Suspension suspension = new Suspension(
        CalibrationActivationEventPort.eventId(activationId, "CALIBRATION_SUSPENDED"),
        activationId, course, "COURSE", null, "SKILLS_CHANGED", occurredAt);

    new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
      assertThat(eventPort.activated(activation, new Correlation("req-contract", TRACEPARENT))).isTrue();
      assertThat(eventPort.suspended(suspension, new Correlation("req-contract", TRACEPARENT))).isTrue();
    });

    assertThat(activation.eventId()).isNotEqualTo(activation.activationId());
    assertThat(suspension.eventId()).isNotEqualTo(suspension.activationId());
    assertThat(activation.eventId()).isNotEqualTo(suspension.eventId());
    Map<String, Object> activated = outboxRow(activation.eventId());
    assertThat(activated.get("payload").toString())
        .contains("activation_id", "course_id", "calibration_run_id", "occurred_at")
        .doesNotContain("activationId", "courseId", "calibrationRunId");
    assertPayloadMatchesAsyncApi(activated, "CalibrationActivatedEvent");
    Map<String, Object> suspended = outboxRow(suspension.eventId());
    assertThat(suspended.get("payload").toString())
        .contains("activation_id", "course_id", "reason_code", "occurred_at")
        .doesNotContain("activationId", "reasonCode");
    assertPayloadMatchesAsyncApi(suspended, "CalibrationSuspendedEvent");
  }

  @Test
  void serviceEmitsAndCommitsTheActivationEventInTheCallerTransaction() {
    Fixture fixture = fixture();
    var workflow = workflowPublishingActivation(fixture);

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status ->
                service(fixture, workflow)
                    .activateAndMigrate(
                        fixture.course(), fixture.runId(), fixture.actor(), fixture.token(),
                        Set.of(fixture.challenge())));

    Map<String, Object> row =
        jdbc.queryForMap(
            "select event_type, message_key, request_id, traceparent from llm.event_outbox"
                + " where message_key = ?",
            fixture.course().toString());
    assertThat(row.get("event_type")).isEqualTo("CALIBRATION_ACTIVATED");
    assertThat(row.get("message_key")).isEqualTo(fixture.course().toString());
    assertThat(row.get("request_id")).isEqualTo("req-service");
    assertThat(row.get("traceparent")).isEqualTo(TRACEPARENT);
  }

  @Test
  void serviceActivationRollsBackWithAFailingTransaction() {
    Fixture fixture = fixture();
    var workflow = workflowPublishingActivation(fixture);
    CalibrationActivationService service = service(fixture, workflow);

    assertThatThrownBy(
            () ->
                new TransactionTemplate(transactionManager)
                    .executeWithoutResult(
                        status -> {
                          service.activateAndMigrate(
                              fixture.course(), fixture.runId(), fixture.actor(), fixture.token(),
                              Set.of(fixture.challenge()));
                          throw new IllegalStateException("forced failure after the state change");
                        }))
        .isInstanceOf(IllegalStateException.class);
    assertThat(countByCourse(fixture.course())).isZero();
  }

  private CalibrationActivationService service(Fixture fixture) {
    return service(fixture, mock(CalibrationWorkflowService.class));
  }

  private CalibrationActivationService service(Fixture fixture, CalibrationWorkflowService workflow) {
    var assignments = mock(ChallengeCalibrationAssignmentRepository.class);
    var audit = mock(AuditRepository.class);
    var runs = mock(CalibrationRunRepository.class);
    var hierarchy = mock(CalibrationHierarchyPort.class);
    when(assignments.migrate(fixture.course(), fixture.runId(), Set.of(fixture.challenge())))
        .thenReturn(1);
    when(runs.findTargets(fixture.course(), fixture.runId()))
        .thenReturn(Optional.of(new CalibrationRunTargets(UUID.randomUUID(), UUID.randomUUID())));
    when(runs.find(fixture.course(), fixture.runId())).thenReturn(Optional.of(run(fixture)));
    return new CalibrationActivationService(
        workflow, new CalibrationChallengeMigration(assignments, confirmations), audit,
        mock(CalibrationSkillsVersions.class), mock(CalibrationExpirationService.class),
        new CalibrationBaselinePersistence(runs, hierarchy, eventPort));
  }

  private CalibrationWorkflowService workflowPublishingActivation(Fixture fixture) {
    var workflow = mock(CalibrationWorkflowService.class);
    doAnswer(invocation -> {
      UUID activationId = UUID.randomUUID();
      eventPort.activated(new Activation(
          CalibrationActivationEventPort.eventId(activationId, "CALIBRATION_ACTIVATED"),
          activationId, fixture.course(), "COURSE",
          fixture.runId(), null, OffsetDateTime.now()), new Correlation("req-service", TRACEPARENT));
      return null;
    }).when(workflow).activate(fixture.course(), fixture.runId(), fixture.actor());
    return workflow;
  }

  private Fixture fixture() {
    UUID course = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    courses.add(owned(course));
    CallerIdentity actor =
        new CallerIdentity("admin-service", UUID.randomUUID(), "req-service", "trace-service");
    String token = confirmations.issue(course, runId, Set.of(challenge));
    return new Fixture(course, runId, challenge, actor, token);
  }

  private static CalibrationRunRepository.Run run(Fixture fixture) {
    return new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(fixture.runId(), fixture.course(), "COURSE"),
        new CalibrationRunRepository.RunProgress("PASSED", 100),
        new CalibrationRunRepository.RunTargets(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit(
            "MANUAL", java.time.Instant.now(), null, null, null, null));
  }

  private int countByActivation(UUID activationId) {
    return jdbc.queryForObject(
        "select count(*) from llm.event_outbox where event_id = ?", Integer.class, activationId);
  }

  private int countByEvent(UUID eventId) {
    return jdbc.queryForObject(
        "select count(*) from llm.event_outbox where event_id = ?", Integer.class, eventId);
  }

  private Map<String, Object> outboxRow(UUID eventId) {
    return jdbc.queryForMap(
        "select event_id, event_type, producer, topic, payload::text as payload"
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
    assertThat(row.get("event_type")).isEqualTo(eventProperties.get("event_type") instanceof Map<?, ?> type
        ? ((Map<String, Object>) type).get("const") : null);
    assertThat(row.get("topic")).isEqualTo("llm.events");
    assertThat(row.get("producer")).isEqualTo("tema-07-llm-service");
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

  private int countByCourse(UUID course) {
    return jdbc.queryForObject(
        "select count(*) from llm.event_outbox where message_key = ?",
        Integer.class,
        course.toString());
  }

  private record Fixture(
      UUID course, UUID runId, UUID challenge, CallerIdentity actor, String token) { }
}
