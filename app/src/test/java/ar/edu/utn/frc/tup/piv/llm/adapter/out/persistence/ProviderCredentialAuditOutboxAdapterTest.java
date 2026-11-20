package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact.Action;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact.Changes;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact.Funds;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact.Subject;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAdminEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderAdminAuditTrail;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.yaml.snakeyaml.Yaml;

/** Issue 511 contra Postgres real: cada hecho deja una fila en {@code audit_events} y, si se publica,
 * una en el outbox hacia {@code llm.events} con la credencial como clave y su organización; el
 * {@code event_id} es determinístico; el cuerpo es el que declara el AsyncAPI y no lleva secretos; y
 * si el evento no se puede encolar, el cambio y su auditoría se deshacen. */
class ProviderCredentialAuditOutboxAdapterTest {
  private static final Instant AT = Instant.parse("2026-11-20T15:00:00.123Z");
  private static final String TRACE = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static TransactionTemplate transactions;
  private final ObjectMapper mapper = new ObjectMapper();
  private final ProviderCredentialAuditOutboxAdapter outbox = new ProviderCredentialAuditOutboxAdapter(jdbc, mapper);
  private final AuditRepository audit = new AuditRepository(jdbc);
  private final UUID organization = UUID.randomUUID();
  private final UUID credential = UUID.randomUUID();
  private final UUID user = UUID.randomUUID();

  @BeforeAll
  static void start() {
    postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
    postgres.start();
    Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true)
        .placeholders(Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
        .load().migrate();
    var dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    jdbc = new JdbcTemplate(dataSource);
    transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private ProviderAdminFact fact(Action action, String scope, UUID course, Changes changes, Funds funds) {
    return new ProviderAdminFact(UUID.randomUUID(), action,
        new Subject(credential, "Groq tutor", "openai-compatible", scope, course, organization),
        new CallerIdentity("backoffice-service", user, "req-511", TRACE), AT, changes, funds);
  }

  private Map<String, Object> queued(ProviderAdminFact fact) {
    return jdbc.queryForMap("select topic, message_key, event_type, producer, occurred_at, payload::text payload,"
        + " request_id, traceparent, organization_id from llm.event_outbox where event_id = ?", fact.eventId());
  }

  private int queuedFor() {
    return jdbc.queryForObject("select count(*) from llm.event_outbox where message_key = ?", Integer.class,
        credential.toString());
  }

  @Test
  void aFactIsQueuedOnLlmEventsKeyedByTheCredentialWithItsOrganizationAndTheMomentItHappened() throws Exception {
    var fact = fact(Action.SECRET_ROTATED, "GLOBAL", null, null, null);

    assertThat(outbox.publish(fact)).isTrue();

    var row = queued(fact);
    assertThat(row).containsEntry("topic", KafkaTopics.LLM_EVENTS).containsEntry("message_key", credential.toString())
        .containsEntry("event_type", "PROVIDER_CREDENTIAL_SECRET_ROTATED")
        .containsEntry("producer", "tema-07-llm-service").containsEntry("organization_id", organization)
        .containsEntry("request_id", "req-511");
    assertThat(((Timestamp) row.get("occurred_at")).toInstant()).isEqualTo(AT);
    assertThat((String) row.get("traceparent")).as("hijo de la traza del pedido")
        .startsWith("00-4bf92f3577b34da6a3ce929d0e0e4736-").isNotEqualTo(TRACE);
    JsonNode payload = mapper.readTree((String) row.get("payload"));
    assertThat(payload.get("schema_version").asInt()).isEqualTo(1);
    assertThat(payload.get("credential_id").asText()).isEqualTo(credential.toString());
    assertThat(payload.get("occurred_at").asText()).isEqualTo("2026-11-20T15:00:00.123Z");
    assertThat(payload.get("actor").get("user_id").asText()).isEqualTo(user.toString());
    assertThat(payload.get("actor").get("kind").asText()).isEqualTo("PERSON");
    assertThat(payload.get("actor").get("via_service").asText()).isEqualTo("backoffice-service");
    assertThat(payload.get("entity").get("display_name").asText()).isEqualTo("Groq tutor");
    assertThat(payload.has("changes") || payload.has("funds") || payload.has("reason")).isFalse();
  }

  @Test
  void theSameFactIsQueuedOnlyOnceAndAnotherFactOfTheSameCredentialGetsItsOwnRow() {
    var fact = fact(Action.CREATED, "GLOBAL", null, null, null);

    assertThat(outbox.publish(fact)).isTrue();
    assertThat(outbox.publish(fact)).as("reentrega del mismo hecho").isFalse();
    assertThat(outbox.publish(fact(Action.CREATED, "GLOBAL", null, null, null))).isTrue();

    assertThat(queuedFor()).isEqualTo(2);
  }

  @Test
  void aUserThatArrivesDirectlyHasNoIntermediaryAndABrokenCorrelationIsLeftForTheRelay() throws Exception {
    var fact = new ProviderAdminFact(UUID.randomUUID(), Action.DISABLED,
        new Subject(credential, "Groq", "openai-compatible", "COURSE", UUID.randomUUID(), organization),
        new CallerIdentity(user.toString(), user, " ", "no-es-una-traza", true), AT, null, null);

    outbox.publish(fact);

    var row = queued(fact);
    assertThat(row.get("request_id")).isNull();
    assertThat(row.get("traceparent")).isNull();
    JsonNode payload = mapper.readTree((String) row.get("payload"));
    assertThat(payload.get("actor").has("via_service")).isFalse();
    assertThat(payload.get("entity").get("course_cohort_id").asText()).isEqualTo(fact.credential().courseCohortId().toString());
  }

  @Test
  @SuppressWarnings("unchecked")
  void everyPayloadIsWhatTheContractDeclaresAndTheOperationIsStillOnlyProposed() throws Exception {
    Map<String, Object> root = contract();
    Map<String, Object> operation = map(map(root, "operations"), "publishProviderCredentialAudit");
    assertThat(operation).containsEntry("action", "send").containsEntry("x-implementation-status", "proposed")
        .containsEntry("x-message-key", "credential_id");
    assertThat(map(operation, "channel").get("$ref")).isEqualTo("#/channels/" + KafkaTopics.LLM_EVENTS);
    Map<String, Object> messages = map(map(map(root, "channels"), KafkaTopics.LLM_EVENTS), "messages");
    assertThat(map(messages, "providerCredentialAudited").get("$ref"))
        .isEqualTo("#/components/messages/ProviderCredentialAudited");
    Map<String, Object> message = map(map(map(root, "components"), "messages"), "ProviderCredentialAudited");
    assertThat(map(message, "payload").get("$ref")).isEqualTo("#/components/schemas/ProviderCredentialAuditEvent");
    Map<String, Object> declared = map(map(map(root, "components"), "schemas"), "ProviderCredentialAuditEvent");
    Map<String, Object> own = ((List<Map<String, Object>>) declared.get("allOf")).get(1);
    assertThat((List<String>) own.get("required")).containsExactly("organization_id");
    Map<String, Object> properties = map(own, "properties");
    assertThat((List<String>) map(properties, "event_type").get("enum"))
        .containsExactlyInAnyOrderElementsOf(List.of(Action.values()).stream().map(Action::eventType).toList());
    Map<String, Object> schema = map(properties, "payload");

    var renamed = fact(Action.UPDATED, "COURSE", UUID.randomUUID(), new Changes("Groq", "Groq tutor",
        List.of("baseUrl")), null);
    var reconfigured = fact(Action.UPDATED, "GLOBAL", null, new Changes(null, null, List.of("baseUrl")), null);
    var topUp = fact(Action.FUNDS_TOPPED_UP, "GLOBAL", null, null,
        new Funds("TOP_UP", new BigDecimal("15.0000"), "recarga de noviembre", new BigDecimal("55.0000")));
    var set = fact(Action.FUNDS_SET, "GLOBAL", null, null, new Funds("SET", new BigDecimal("40"), "ajuste", null));
    var samples = List.of(fact(Action.CREATED, "GLOBAL", null, null, null), renamed, reconfigured,
        fact(Action.SECRET_ROTATED, "GLOBAL", null, null, null), fact(Action.DISABLED, "GLOBAL", null, null, null),
        topUp, set);
    for (ProviderAdminFact sample : samples) {
      outbox.publish(sample);
      conforms(mapper.readTree((String) queued(sample).get("payload")), schema, sample.action().eventType());
    }

    JsonNode edit = mapper.readTree((String) queued(renamed).get("payload"));
    assertThat(edit.get("changes").get("display_name").get("before").asText()).isEqualTo("Groq");
    assertThat(edit.get("changes").get("display_name").get("after").asText()).isEqualTo("Groq tutor");
    assertThat(edit.get("changes").get("configuration_keys")).hasSize(1);
    assertThat(mapper.readTree((String) queued(reconfigured).get("payload")).get("changes").has("display_name"))
        .isFalse();
    JsonNode funds = mapper.readTree((String) queued(topUp).get("payload"));
    assertThat(funds.get("funds").get("movement_id").asText()).isEqualTo(topUp.id().toString());
    assertThat(funds.get("funds").get("amount_usd").asText()).isEqualTo("15.0000");
    assertThat(funds.get("funds").get("funded_usd_after").asText()).isEqualTo("55.0000");
    assertThat(funds.get("reason").asText()).isEqualTo("recarga de noviembre");
    assertThat(mapper.readTree((String) queued(set).get("payload")).get("funds").has("funded_usd_after")).isFalse();
  }

  @Test
  void theAuditRowKeepsWhoWhenTheCourseAndTheOrganizationAndNoSensitiveValue() throws Exception {
    UUID course = UUID.randomUUID();
    var fact = fact(Action.UPDATED, "COURSE", course, new Changes("Groq", "Groq tutor", List.of("baseUrl")), null);

    audit.append(fact);

    var row = jdbc.queryForMap("select action, actor_service, actor_user_id, resource_type, resource_id, request_id,"
        + " traceparent, details::text details, occurred_at, course_id, organization_id from llm.audit_events"
        + " where id = ?", fact.id());
    assertThat(row).containsEntry("action", "provider-credential.updated")
        .containsEntry("actor_service", "backoffice-service").containsEntry("actor_user_id", user)
        .containsEntry("resource_type", "provider-credential").containsEntry("resource_id", credential)
        .containsEntry("request_id", "req-511").containsEntry("traceparent", TRACE)
        .containsEntry("course_id", course).containsEntry("organization_id", organization);
    assertThat(((Timestamp) row.get("occurred_at")).toInstant()).isEqualTo(AT);
    JsonNode details = mapper.readTree((String) row.get("details"));
    assertThat(details.get("display_name").asText()).isEqualTo("Groq tutor");
    assertThat(details.get("display_name_before").asText()).isEqualTo("Groq");
    assertThat(details.get("configuration_keys").get(0).asText()).isEqualTo("baseUrl");
  }

  @Test
  void theChangeItsAuditRowAndItsEventAreCommittedTogetherOrNotAtAll() {
    UUID id = jdbc.queryForObject(
        "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
            + " secret_mask, created_by_user_id, scope, organization_id) values ('fake', ?, ?, ?, 'x', ?, 'GLOBAL', ?)"
            + " returning id",
        UUID.class, "Antes " + credential, new byte[] {0}, new byte[] {0}, user, organization);
    var current = new Credential(new CredentialIdentity(id, "fake", "Antes " + credential, organization),
        new CredentialSecrets(null, null, "x"), new CredentialStatus(Map.of(), "ACTIVE", AT));
    var actor = new CallerIdentity("backoffice-service", user, "req-511", TRACE);
    var changes = new Changes("Antes " + credential, "Después " + credential, List.of());
    Runnable rename = () -> jdbc.update("update llm.provider_credentials set display_name = ? where id = ?",
        "Después " + credential, id);
    ProviderAdminEventPort broken = fact -> {
      throw new IllegalStateException("outbox caído");
    };

    assertThatThrownBy(() -> trail(broken).updated(current, changes, actor, rename)).hasMessage("outbox caído");

    assertThat(name(id)).as("el cambio se deshizo").isEqualTo("Antes " + credential);
    assertThat(auditRows(id)).isZero();

    trail(outbox).updated(current, changes, actor, rename);

    assertThat(name(id)).isEqualTo("Después " + credential);
    assertThat(auditRows(id)).isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.event_outbox where message_key = ? and event_type ="
        + " 'PROVIDER_CREDENTIAL_UPDATED'", Integer.class, id.toString())).isEqualTo(1);
  }

  private ProviderAdminAuditTrail trail(ProviderAdminEventPort events) {
    return new ProviderAdminAuditTrail(transactions, audit, events, null, Clock.fixed(AT, ZoneOffset.UTC));
  }

  private static String name(UUID id) {
    return jdbc.queryForObject("select display_name from llm.provider_credentials where id = ?", String.class, id);
  }

  private static int auditRows(UUID id) {
    return jdbc.queryForObject("select count(*) from llm.audit_events where resource_id = ?", Integer.class, id);
  }

  // Todo campo enviado está declarado, todo obligatorio viaja y los valores cerrados respetan su lista.
  @SuppressWarnings("unchecked")
  private static void conforms(JsonNode value, Map<String, Object> schema, String path) {
    if (schema.containsKey("const")) {
      assertThat(value.asText()).as(path).isEqualTo(String.valueOf(schema.get("const")));
    }
    if (schema.containsKey("enum")) {
      assertThat((List<String>) schema.get("enum")).as(path).contains(value.asText());
    }
    if (!"object".equals(schema.get("type"))) {
      return;
    }
    assertThat(schema.get("additionalProperties")).as("%s is closed", path).isEqualTo(false);
    Map<String, Object> properties = map(schema, "properties");
    List<String> required = schema.containsKey("required") ? (List<String>) schema.get("required") : List.of();
    for (String field : required) {
      assertThat(value.has(field)).as("%s.%s is required", path, field).isTrue();
    }
    value.fieldNames().forEachRemaining(field -> {
      assertThat(properties).as("%s.%s is declared", path, field).containsKey(field);
      conforms(value.get(field), (Map<String, Object>) properties.get(field), path + "." + field);
    });
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Map<String, Object> parent, String key) {
    Map<String, Object> child = (Map<String, Object>) parent.get(key);
    assertThat(child).as("%s declared in the AsyncAPI", key).isNotNull();
    return child;
  }

  private static Map<String, Object> contract() throws IOException {
    for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
      Path candidate = dir.resolve("docs").resolve("contracts").resolve("llm-service.asyncapi.yaml");
      if (Files.exists(candidate)) {
        try (InputStream in = Files.newInputStream(candidate)) {
          return new Yaml().load(in);
        }
      }
    }
    throw new IllegalStateException("docs/contracts/llm-service.asyncapi.yaml not found");
  }
}
