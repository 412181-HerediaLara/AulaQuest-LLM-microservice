package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Fondos por key (tarea 10131): saldo y carga por key global, con Postgres real. */
@DisplayName("/api/llm/admin/consumption/credentials")
class AiCredentialFundsControllerIT extends AbstractIntegrationIT {

  private static final String CREDENTIALS = "/api/llm/admin/consumption/credentials";
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");

  private UUID global;
  private UUID mine;

  @BeforeEach
  void seed() {
    jdbc.update("delete from llm.ai_call_log");
    jdbc.update("delete from llm.ai_provider_funds");
    jdbc.update("delete from llm.idempotency_requests where operation like 'consumption.%'");
    global = credential("GLOBAL", null);
    mine = credential("USER", TEACHER);
    call(global, "2.50000000");
    call(null, "9.00000000");
  }

  // Sin limpiar, el consumo sembrado agota el presupuesto diario del Gateway para los ITs que siguen.
  @AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.ai_call_log");
    jdbc.update("delete from llm.ai_provider_funds");
    jdbc.update("delete from llm.provider_credentials where id in (?, ?)", global, mine);
  }

  private UUID credential(String scope, UUID owner) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into llm.provider_credentials (id, provider_key, display_name, public_configuration,"
            + " secret_mask, created_by_user_id, state, scope, secret_source, secret_ref,"
            + " secret_version, owner_user_id, course_cohort_id) values (?, 'fake', ?, '{}'::jsonb, 'No necesita clave',"
            + " ?, 'ACTIVE', ?::llm.provider_credential_scope, 'VAULT', ?, 1, ?, ?)",
        id, "Fondos " + id, TEACHER, scope, "tpi/g03/llm-providers/it/" + id, owner,
        "COURSE".equals(scope) ? COURSE : null);
    return id;
  }

  private void call(UUID credential, String cost) {
    jdbc.update(
        "insert into llm.ai_call_log (occurred_at, function_key, provider, model, domain,"
            + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd,"
            + " latency_ms, outcome, attempts, credential_id) values (?, 'TUTOR', 'fake', 'm1',"
            + " 'tutor', ?, true, 100, 40, ?, 1, 'OK', 1, ?)",
        Timestamp.from(Instant.now()), COURSE, new BigDecimal(cost), credential);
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

  private static MockHttpServletRequestBuilder declare(UUID credential, String amount, String reason) {
    return admin(put(CREDENTIALS + "/" + credential + "/funds"))
        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
        .content("{\"amount_usd\":\"" + amount + "\",\"reason\":\"" + reason + "\"}");
  }

  private static List<String> ids(JsonNode list) {
    var ids = new ArrayList<String>();
    list.get("items").forEach(item -> ids.add(item.get("credential_id").asText()));
    return ids;
  }

  private int fundsRows() {
    return jdbc.queryForObject("select count(*) from llm.ai_provider_funds", Integer.class);
  }

  @Test
  @DisplayName("GET: lista solo las keys globales, con lo consumido por cada una")
  void onlyGlobalKeysAreListedWithTheirOwnConsumption() throws Exception {
    var body = body(mvc.perform(admin(get(CREDENTIALS))).andExpect(status().isOk()));

    assertThat(ids(body)).contains(global.toString()).doesNotContain(mine.toString());
    for (JsonNode item : body.get("items")) {
      if (item.get("credential_id").asText().equals(global.toString())) {
        assertThat(item.get("consumed_usd").asText()).isEqualTo("2.5000");
      }
    }
  }

  @Test
  @DisplayName("PUT funds: guarda la carga de la key y devuelve el saldo")
  void declaringFundsForAKeyReturnsItsBalance() throws Exception {
    var body = body(mvc.perform(declare(global, "10", "recarga")).andExpect(status().isOk()));

    assertThat(body.get("credential_id").asText()).isEqualTo(global.toString());
    assertThat(body.get("funded_usd").asText()).isEqualTo("10.0000");
    assertThat(body.get("remaining_usd").asText()).isEqualTo("7.5000");
    assertThat(jdbc.queryForObject("select credential_id from llm.ai_provider_funds", UUID.class))
        .isEqualTo(global);
  }

  @Test
  void twoGlobalKeysKeepTheirFundsSeparateFromProviderAndNonGlobalCredentials() throws Exception {
    UUID second = credential("GLOBAL", null);
    UUID course = credential("COURSE", null);
    try {
      call(second, "1.00000000");
      call(course, "3.00000000");
      call(mine, "4.00000000");
      String key = UUID.randomUUID().toString();
      for (int replay = 0; replay < 2; replay++) {
        mvc.perform(admin(put(CREDENTIALS + "/" + global + "/funds"))
                .header(IDEMPOTENCY_KEY, key).content("{\"amount_usd\":\"10\",\"reason\":\"IT readiness\"}"))
            .andExpect(status().isOk());
      }
      mvc.perform(declare(second, "20", "IT readiness")).andExpect(status().isOk());
      var provider = body(mvc.perform(admin(put("/api/llm/admin/consumption/providers/fake/funds"))
              .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
              .content("{\"amount_usd\":\"100\",\"reason\":\"IT provider only\"}"))
          .andExpect(status().isOk()));
      assertThat(provider.get("funded_usd").asText()).isEqualTo("100.0000");
      assertThat(provider.get("consumed_usd").asText()).isEqualTo("19.5000");
      assertThat(provider.get("remaining_usd").asText()).isEqualTo("80.5000");
      var credentials = body(mvc.perform(admin(get(CREDENTIALS))).andExpect(status().isOk()));
      assertThat(ids(credentials)).contains(global.toString(), second.toString())
          .doesNotContain(mine.toString(), course.toString());
      for (JsonNode item : credentials.get("items")) {
        if (item.get("credential_id").asText().equals(second.toString())) {
          assertThat(item.get("funded_usd").asText()).isEqualTo("20.0000");
          assertThat(item.get("remaining_usd").asText()).isEqualTo("19.0000");
        }
        if (item.get("credential_id").asText().equals(global.toString())) {
          assertThat(item.get("remaining_usd").asText()).isEqualTo("7.5000");
        }
      }
      assertThat(fundsRows()).isEqualTo(3);
      mvc.perform(declare(course, "5", "no global")).andExpect(status().isNotFound());
    } finally {
      jdbc.update("delete from llm.ai_call_log where credential_id in (?, ?)", second, course);
      jdbc.update("delete from llm.ai_provider_funds where credential_id = ?", second);
      jdbc.update("delete from llm.provider_credentials where id in (?, ?)", second, course);
    }
  }

  @Test
  @DisplayName("Un monto inválido responde 422 invalid_amount, no 500")
  void anInvalidAmountIs422() throws Exception {
    for (String amount : new String[] {"-1", "veinte", ""}) {
      var problem =
          body(
              mvc.perform(declare(global, amount, "recarga"))
                  .andExpect(status().isUnprocessableEntity())
                  .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)));
      assertThat(problem.get("error").asText()).isEqualTo("invalid_amount");
    }
    assertThat(fundsRows()).isZero();
  }

  @Test
  @DisplayName("Sin motivo o sin Idempotency-Key responde 422 con el parámetro")
  void aMissingReasonOrKeyIs422() throws Exception {
    var reason = body(mvc.perform(declare(global, "5", " ")).andExpect(status().isUnprocessableEntity()));
    var key =
        body(
            mvc.perform(admin(put(CREDENTIALS + "/" + global + "/funds"))
                    .content("{\"amount_usd\":\"5\",\"reason\":\"alta\"}"))
                .andExpect(status().isUnprocessableEntity()));

    assertThat(reason.get("parameter").asText()).isEqualTo("reason");
    assertThat(key.get("parameter").asText()).isEqualTo(IDEMPOTENCY_KEY);
    assertThat(fundsRows()).isZero();
  }

  @Test
  @DisplayName("Una key que no es global (o no existe) responde 404")
  void aKeyThatIsNotGlobalIs404() throws Exception {
    mvc.perform(declare(mine, "5", "alta")).andExpect(status().isNotFound());
    mvc.perform(declare(UUID.randomUUID(), "5", "alta")).andExpect(status().isNotFound());

    assertThat(fundsRows()).isZero();
  }

  @Test
  @DisplayName("Un docente recibe 403 en la lectura y en la carga")
  void nonAdminIsForbidden() throws Exception {
    mvc.perform(asTeacher(get(CREDENTIALS), UUID.randomUUID())).andExpect(status().isForbidden());
    mvc.perform(
            asTeacher(put(CREDENTIALS + "/" + global + "/funds"), UUID.randomUUID())
                .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
                .content("{\"amount_usd\":\"5\",\"reason\":\"alta\"}"))
        .andExpect(status().isForbidden());

    assertThat(fundsRows()).isZero();
  }

  @Test
  @DisplayName("Un usuario ADMIN con su sesion del Gateway lee y carga; sin ADMIN, 403")
  void anAdminUserFromTheGatewayReadsAndDeclares() throws Exception {
    UUID adminUser = UUID.randomUUID();
    mvc.perform(
            get(CREDENTIALS)
                .header("X-Principal-Type", "user")
                .header("X-User-Id", adminUser.toString())
                .header("X-User-Roles", "ADMIN"))
        .andExpect(status().isOk());
    mvc.perform(
            put(CREDENTIALS + "/" + global + "/funds")
                .header("X-Principal-Type", "user")
                .header("X-User-Id", adminUser.toString())
                .header("X-User-Roles", "ADMIN")
                .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount_usd\":\"5\",\"reason\":\"alta\"}"))
        .andExpect(status().isOk());
    mvc.perform(
            get(CREDENTIALS)
                .header("X-Principal-Type", "user")
                .header("X-User-Id", UUID.randomUUID().toString())
                .header("X-User-Roles", "STUDENT"))
        .andExpect(status().isForbidden());

    assertThat(fundsRows()).isEqualTo(1);
  }
}
