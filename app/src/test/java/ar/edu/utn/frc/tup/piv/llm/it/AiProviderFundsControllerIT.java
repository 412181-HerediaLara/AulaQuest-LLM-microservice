package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiProviderFundsRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.FundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Etapa 3 (3.6): saldo por proveedor y carga de fondos, con Postgres real. */
@DisplayName("/api/llm/admin/consumption/providers")
class AiProviderFundsControllerIT extends AbstractIntegrationIT {

  private static final String PROVIDERS = "/api/llm/admin/consumption/providers";
  private static final String SUMMARY = "/api/llm/admin/consumption/summary";
  private static final String GROQ_FUNDS = PROVIDERS + "/groq/funds";
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  private static final Path EXAMPLES = Path.of("..", "docs", "contracts", "examples", "consumo-ia");
  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");
  private static final UUID COURSE_NO_AI = UUID.fromString("c0a80101-0000-4000-8000-000000000003");

  @Autowired private AiProviderFundsRepository fundsRepository;

  @BeforeEach
  void seed() {
    jdbc.update("delete from llm.ai_call_log");
    jdbc.update("delete from llm.ai_provider_funds");
    jdbc.update("delete from llm.idempotency_requests where operation like 'consumption.%'");
    row("acme", COURSE, true, "3.25000000");
    row("groq", COURSE_NO_AI, false, "15.00000000");
  }

  private void row(String provider, UUID course, boolean aiEnabled, String cost) {
    jdbc.update(
        "insert into llm.ai_call_log (occurred_at, organization_id, function_key, provider, model, domain,"
            + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd,"
            + " latency_ms, outcome, attempts) values (?, ?, 'TUTOR', ?, 'm1', 'tutor', ?, ?, 100,"
            + " 40, ?, 1, 'OK', 1)",
        Timestamp.from(Instant.now()),
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID,
        provider,
        course,
        aiEnabled,
        new BigDecimal(cost));
  }

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Service-Scopes", "llm.golden-set.manage")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Actor-Id", TEACHER.toString())
        .header("X-User-Roles", "ADMIN")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private static MockHttpServletRequestBuilder declare(
      String path, String key, String amount, String reason) {
    var request = admin(put(path)).content(payload(amount, reason));
    return key == null ? request : request.header(IDEMPOTENCY_KEY, key);
  }

  private static String payload(String amount, String reason) {
    return "{\"amount_usd\":" + quoted(amount) + ",\"reason\":" + quoted(reason) + "}";
  }

  private static String quoted(String text) {
    return text == null ? "null" : "\"" + text + "\"";
  }

  private static List<String> keys(JsonNode node) {
    var names = new ArrayList<String>();
    node.fieldNames().forEachRemaining(names::add);
    return names.stream().sorted().toList();
  }

  private JsonNode example(String file) throws Exception {
    return json.readTree(Files.readString(EXAMPLES.resolve(file)));
  }

  private JsonNode item(JsonNode list, String provider) {
    for (JsonNode item : list.get("items")) {
      if (provider.equals(item.get("provider_key").asText())) {
        return item;
      }
    }
    return null;
  }

  private int fundsRows() {
    return jdbc.queryForObject("select count(*) from llm.ai_provider_funds", Integer.class);
  }

  @Test
  @DisplayName("La migracion de fondos aplica: la tabla de fondos, sus movimientos y los indices existen")
  void migrationCreatesTheFundsTableAndTheProviderIndex() {
    var columns =
        jdbc.queryForList(
            "select column_name from information_schema.columns where table_schema = 'llm' and"
                + " table_name = 'ai_provider_funds' order by column_name",
            String.class);
    var indexes =
        jdbc.queryForList("select indexname from pg_indexes where schemaname = 'llm'", String.class);
    var version =
        jdbc.queryForObject(
            "select success from llm.flyway_schema_history where version = '83'", Boolean.class);

    assertThat(columns)
        .containsExactly(
            "amount_usd", "created_at", "created_by", "credential_id", "id", "movement", "organization_id",
            "provider_key", "reason", "seq");
    assertThat(indexes).contains("ai_provider_funds_latest_idx", "ai_call_log_provider_time_idx",
        "ai_provider_funds_credential_latest_idx", "ai_call_log_credential_time_idx")
        .doesNotContain("ai_call_log_credential_idx", "ai_provider_funds_credential_movement_idx");
    assertThat(version).isTrue();
  }

  @Test
  @DisplayName("Fondos: una carga sin motivo la rechaza la base, no solo el servicio")
  void theDatabaseRejectsAFundsRowWithoutReason() {
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                jdbc.update(
                    "insert into llm.ai_provider_funds (provider_key, amount_usd, reason, created_by)"
                        + " values ('groq', 1, null, ?)",
                    UUID.randomUUID()))
        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("El repositorio conserva el historial append-only de la carga por proveedor")
  void theRepositoryKeepsTheAppendOnlyHistoryPerProvider() {
    fundsRepository.append(entry("groq", "10.0000", "2026-10-01T09:00:00Z"));
    fundsRepository.append(entry("groq", "40.0000", "2026-10-05T09:00:00Z"));
    fundsRepository.append(entry("acme", "7.5000", "2026-10-02T09:00:00Z"));

    assertThat(fundsRows()).isEqualTo(3);
    assertThat(jdbc.queryForObject(
        "select amount_usd from llm.ai_provider_funds where provider_key = 'groq'"
            + " order by created_at desc limit 1", BigDecimal.class))
        .isEqualByComparingTo("40");
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.ai_provider_funds where provider_key = 'groq'", Integer.class)).isEqualTo(2);
  }

  private final List<UUID> createdKeys = new ArrayList<>();

  @org.junit.jupiter.api.AfterEach
  void dropKeys() {
    for (UUID key : createdKeys) {
      jdbc.update("delete from llm.ai_call_log where credential_id = ?", key);
      jdbc.update("delete from llm.ai_provider_funds where credential_id = ?", key);
      jdbc.update("delete from llm.provider_credentials where id = ?", key);
    }
  }

  /** Una key global del proveedor con un saldo cargado hace una hora y un consumo de ahora. */
  private UUID fundedKey(String provider, String funded, UUID course, boolean aiEnabled, String cost) {
    UUID id = UUID.randomUUID();
    createdKeys.add(id);
    jdbc.update(
        "insert into llm.provider_credentials (id, provider_key, display_name, public_configuration,"
            + " secret_mask, created_by_user_id, state, scope, secret_source, secret_ref,"
            + " secret_version, organization_id) values (?, ?, ?, '{}'::jsonb, 'No necesita clave',"
            + " ?, 'ACTIVE', 'GLOBAL'::llm.provider_credential_scope, 'VAULT', ?, 1, ?)",
        id, provider, "Key " + id, TEACHER, "tpi/g03/llm-providers/it/" + id,
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID);
    fundsRepository.appendMovement(
        entry(provider, funded, Instant.now().minusSeconds(3600).toString()), id, FundsMovement.SET);
    jdbc.update(
        "insert into llm.ai_call_log (occurred_at, function_key, provider, model, domain,"
            + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd,"
            + " latency_ms, outcome, attempts, credential_id) values (?, 'TUTOR', ?, 'm1', 'tutor', ?, ?,"
            + " 100, 40, ?, 1, 'OK', 1, ?)",
        Timestamp.from(Instant.now()), provider, course, aiEnabled, new BigDecimal(cost), id);
    return id;
  }

  private ProviderFundsEntry entry(String provider, String amount, String at) {
    return new ProviderFundsEntry(
        UUID.randomUUID(), provider, new BigDecimal(amount), "test", TEACHER, Instant.parse(at));
  }

  @Test
  @DisplayName("El saldo es la suma de sus keys; lo cargado por proveedor ya no cuenta y lo gastado sin key va aparte")
  void theBalanceAddsUpTheKeysAndTheConsumptionWithoutAKeyIsShownApart() throws Exception {
    fundsRepository.append(entry("acme", "99.0000", "2026-10-01T09:00:00Z"));
    fundsRepository.append(entry("silent", "99.0000", "2026-10-01T09:00:00Z"));
    fundedKey("acme", "20.0000", COURSE, true, "3.25000000");

    var body = body(mvc.perform(admin(get(PROVIDERS))).andExpect(status().isOk()));

    assertThat(body.get("estimated").asBoolean()).isTrue();
    var acme = item(body, "acme");
    assertThat(acme.get("funded_usd").asText()).isEqualTo("20.0000");
    assertThat(acme.get("consumed_usd").asText()).isEqualTo("3.2500");
    assertThat(acme.get("remaining_usd").asText()).isEqualTo("16.7500");
    assertThat(acme.get("keys").asInt()).isEqualTo(1);
    assertThat(acme.get("without_key_usd").asText()).isEqualTo("3.2500");
    assertThat(acme.get("live_status").asText()).isEqualTo("DECLARED_ONLY");
    assertThat(acme.has("live_credit")).isTrue();
    assertThat(acme.get("live_credit").isNull()).isTrue();
    assertThat(acme.get("last_funds_update").get("by").asText()).isEqualTo(TEACHER.toString());
    assertThat(item(body, "silent")).isNull();
  }

  @Test
  @DisplayName("Un proveedor sin keys no tiene saldo: muestra cero, su consumo sin key y ultima carga nula")
  void aProviderWithoutKeysShowsZeroAndWhatItSpentWithoutAKey() throws Exception {
    var body = body(mvc.perform(admin(get(PROVIDERS))).andExpect(status().isOk()));

    var acme = item(body, "acme");
    assertThat(acme.get("funded_usd").asText()).isEqualTo("0.0000");
    assertThat(acme.get("remaining_usd").asText()).isEqualTo("0.0000");
    assertThat(acme.get("keys").asInt()).isZero();
    assertThat(acme.get("without_key_usd").asText()).isEqualTo("3.2500");
    assertThat(acme.has("last_funds_update")).isTrue();
    assertThat(acme.get("last_funds_update").isNull()).isTrue();
  }

  @Test
  @DisplayName("El consumo del curso sin IA solo suma con include_non_ai=true")
  void nonAiConsumptionOnlyCountsWhenAsked() throws Exception {
    var byDefault = body(mvc.perform(admin(get(PROVIDERS))).andExpect(status().isOk()));
    var all =
        body(mvc.perform(admin(get(PROVIDERS).param("include_non_ai", "true"))).andExpect(status().isOk()));

    assertThat(item(byDefault, "groq")).isNull();
    assertThat(item(all, "groq").get("without_key_usd").asText()).isEqualTo("15.0000");
  }

  @Test
  @DisplayName("PUT funds: guarda el total vigente, devuelve el item y audita autor y motivo")
  void declaringFundsReturnsTheItemAndWritesTheAudit() throws Exception {
    var key = UUID.randomUUID().toString();

    var body =
        body(
            mvc.perform(declare(PROVIDERS + "/acme/funds", key, "20", "recarga de octubre"))
                .andExpect(status().isOk()));

    // La carga por proveedor se guarda por compatibilidad, pero el saldo sale de sus keys (no tiene).
    assertThat(body.get("provider_key").asText()).isEqualTo("acme");
    assertThat(body.get("funded_usd").asText()).isEqualTo("0.0000");
    assertThat(body.get("without_key_usd").asText()).isEqualTo("3.2500");
    assertThat(fundsRows()).isEqualTo(1);
    var audit =
        jdbc.queryForMap(
            "select actor_user_id, details::text as details from llm.audit_events where action ="
                + " 'consumption.provider-funds.declared' and resource_id = (select id from"
                + " llm.ai_provider_funds)");
    assertThat(audit.get("actor_user_id")).isEqualTo(TEACHER);
    assertThat(audit.get("details").toString())
        .contains("recarga de octubre")
        .contains("20.0000")
        .contains("acme");
  }

  @Test
  @DisplayName("Repetir la misma clave y el mismo cuerpo no duplica la carga")
  void theSameKeyAndBodyDoNotDuplicate() throws Exception {
    var key = UUID.randomUUID().toString();

    var first = body(mvc.perform(declare(GROQ_FUNDS, key, "40", "alta")).andExpect(status().isOk()));
    var second = body(mvc.perform(declare(GROQ_FUNDS, key, "40", "alta")).andExpect(status().isOk()));

    assertThat(fundsRows()).isEqualTo(1);
    assertThat(second).isEqualTo(first);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.audit_events where resource_id = (select id from"
                    + " llm.ai_provider_funds)",
                Integer.class))
        .isEqualTo(1);
  }

  @Test
  @DisplayName("Repetir la clave con otro cuerpo responde 409 y no guarda nada")
  void theSameKeyWithAnotherBodyIsAConflict() throws Exception {
    var key = UUID.randomUUID().toString();
    mvc.perform(declare(GROQ_FUNDS, key, "40", "alta")).andExpect(status().isOk());

    var problem =
        body(
            mvc.perform(declare(GROQ_FUNDS, key, "41", "alta"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)));

    assertThat(problem.get("type").asText()).isEqualTo("urn:tpi:llm:problem:idempotency-conflict");
    assertThat(problem.get("error").asText()).isEqualTo("idempotency_conflict");
    assertThat(fundsRows()).isEqualTo(1);
  }

  @Test
  @DisplayName("Sin clave o con una clave que no es UUID responde 422 Idempotency-Key")
  void aMissingOrMalformedKeyIs422() throws Exception {
    var missing = body(mvc.perform(declare(GROQ_FUNDS, null, "40", "alta")).andExpect(status().isUnprocessableEntity()));
    var malformed =
        body(mvc.perform(declare(GROQ_FUNDS, "no-es-uuid", "40", "alta")).andExpect(status().isUnprocessableEntity()));

    assertThat(missing.get("parameter").asText()).isEqualTo(IDEMPOTENCY_KEY);
    assertThat(malformed.get("parameter").asText()).isEqualTo(IDEMPOTENCY_KEY);
    assertThat(fundsRows()).isZero();
  }

  @Test
  @DisplayName("Un monto negativo, con 5 decimales o ilegible responde 422 invalid_amount")
  void invalidAmountsAre422() throws Exception {
    for (String amount : new String[] {"-1", "1.00001", "veinte", ""}) {
      var problem =
          body(
              mvc.perform(declare(GROQ_FUNDS, UUID.randomUUID().toString(), amount, "alta"))
                  .andExpect(status().isUnprocessableEntity())
                  .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)));
      assertThat(problem.get("type").asText()).isEqualTo("urn:tpi:llm:problem:invalid-amount");
      assertThat(problem.get("error").asText()).isEqualTo("invalid_amount");
    }
    assertThat(fundsRows()).isZero();
  }

  @Test
  @DisplayName("Un motivo vacio o mayor a 500 caracteres responde 422 reason")
  void aMissingOrTooLongReasonIs422() throws Exception {
    var empty = body(mvc.perform(declare(GROQ_FUNDS, UUID.randomUUID().toString(), "5", " ")).andExpect(status().isUnprocessableEntity()));
    var tooLong =
        body(mvc.perform(declare(GROQ_FUNDS, UUID.randomUUID().toString(), "5", "x".repeat(501))).andExpect(status().isUnprocessableEntity()));

    assertThat(empty.get("parameter").asText()).isEqualTo("reason");
    assertThat(tooLong.get("parameter").asText()).isEqualTo("reason");
    assertThat(fundsRows()).isZero();
  }

  @Test
  @DisplayName("Un proveedor desconocido responde 404 y libera la clave para reintentar")
  void anUnknownProviderIs404AndTheKeyCanBeReused() throws Exception {
    var key = UUID.randomUUID().toString();

    var problem =
        body(
            mvc.perform(declare(PROVIDERS + "/nadie/funds", key, "5", "alta"))
                .andExpect(status().isNotFound()));
    mvc.perform(declare(GROQ_FUNDS, key, "5", "alta")).andExpect(status().isOk());

    assertThat(problem.get("type").asText()).isEqualTo("urn:tpi:llm:problem:not-found");
    assertThat(fundsRows()).isEqualTo(1);
  }

  @Test
  @DisplayName("Un rol distinto de ADMIN recibe 403 en la lectura y en la carga")
  void nonAdminIsForbidden() throws Exception {
    mvc.perform(asTeacher(get(PROVIDERS), UUID.randomUUID()))
        .andExpect(status().isForbidden())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    mvc.perform(
            asTeacher(put(GROQ_FUNDS), UUID.randomUUID())
                .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
                .content(payload("5", "alta")))
        .andExpect(status().isForbidden());

    assertThat(fundsRows()).isZero();
  }

  @Test
  @DisplayName("La forma de /providers y del PUT coincide con el ejemplo del contrato")
  void theShapeMatchesTheContractExample() throws Exception {
    fundedKey("acme", "20.0000", COURSE, true, "3.25000000");
    var list = body(mvc.perform(admin(get(PROVIDERS))).andExpect(status().isOk()));
    var put =
        body(mvc.perform(declare(GROQ_FUNDS, UUID.randomUUID().toString(), "40", "alta")).andExpect(status().isOk()));

    var sample = example("providers.json");
    assertThat(keys(list)).isEqualTo(keys(sample));
    assertThat(keys(item(list, "acme"))).isEqualTo(keys(sample.get("items").get(0)));
    // El gasto del período (4.15.0) solo viene en el GET; la carga deprecada no lo trae.
    assertThat(keys(put)).isEqualTo(keys(sample.get("items").get(0)).stream()
        .filter(name -> !name.startsWith("period_")).toList());
    assertThat(keys(item(list, "acme").get("last_funds_update")))
        .isEqualTo(keys(sample.get("items").get(0).get("last_funds_update")));
    assertThat(keys(example("provider-funds-request.json"))).isEqualTo(keys(json.readTree(payload("1", "x"))));
  }

  @Test
  @DisplayName("summary.balance es la suma de las keys y coincide con el ejemplo")
  void theSummaryBalanceAddsUpTheKeys() throws Exception {
    fundedKey("acme", "20.0000", COURSE, true, "3.25000000");
    fundedKey("groq", "40.0000", COURSE_NO_AI, false, "15.00000000");

    var summary = body(mvc.perform(admin(get(SUMMARY).param("include_non_ai", "true"))).andExpect(status().isOk()));
    var defaults = body(mvc.perform(admin(get(SUMMARY))).andExpect(status().isOk()));

    var balance = summary.get("balance");
    assertThat(balance.get("funded_usd").asText()).isEqualTo("60.0000");
    assertThat(balance.get("consumed_usd").asText()).isEqualTo("18.2500");
    assertThat(balance.get("remaining_usd").asText()).isEqualTo("41.7500");
    // Lo cargado no depende del filtro; lo consumido en el curso sin IA sí.
    assertThat(defaults.get("balance").get("funded_usd").asText()).isEqualTo("60.0000");
    assertThat(defaults.get("balance").get("consumed_usd").asText()).isEqualTo("3.2500");
    assertThat(keys(balance)).isEqualTo(keys(example("summary.json").get("balance")));
    assertThat(balance.get("undeclared_providers").asInt()).isZero();
  }

  @Test
  @DisplayName("summary.balance.undeclared_providers: declarar 0 USD explícito cuenta como declarado")
  void aProviderThatDeclaredZeroIsNotUndeclared() throws Exception {
    fundedKey("acme", "0", COURSE, true, "3.25000000");

    var summary = body(mvc.perform(admin(get(SUMMARY))).andExpect(status().isOk()));

    assertThat(summary.get("balance").get("undeclared_providers").asInt()).isZero();
  }

  @Test
  @DisplayName("summary.balance.undeclared_providers: un proveedor con uso y sin fondos suma 1, y respeta include_non_ai")
  void aProviderWithUsageAndNoFundsIsCountedUnlessItIsNonAi() throws Exception {
    fundedKey("acme", "20.0000", COURSE, true, "3.25000000");

    var withNonAi = body(mvc.perform(admin(get(SUMMARY).param("include_non_ai", "true"))).andExpect(status().isOk()));
    var defaults = body(mvc.perform(admin(get(SUMMARY))).andExpect(status().isOk()));
    var providers = body(mvc.perform(admin(get(PROVIDERS))).andExpect(status().isOk()));

    // groq solo gastó en un curso sin IA y nunca declaró fondos.
    assertThat(withNonAi.get("balance").get("undeclared_providers").asInt()).isEqualTo(1);
    assertThat(defaults.get("balance").get("undeclared_providers").asInt()).isZero();
    // El detalle por proveedor no trae el campo nuevo.
    assertThat(providers.get("items").get(0).has("undeclared_providers")).isFalse();
  }
}
