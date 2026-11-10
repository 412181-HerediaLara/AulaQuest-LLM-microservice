package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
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
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Saldo aproximado por key (2026-10-23), con Postgres real: keys globales,
 * de curso y personales; corrección, recarga y consumo según los tokens. */
@DisplayName("/api/llm/admin/consumption/credentials")
@Import(TestCourseOwnershipConfiguration.class)
class AiCredentialFundsControllerIT extends AbstractIntegrationIT {

  private static final String CREDENTIALS = "/api/llm/admin/consumption/credentials";
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");

  private UUID global;
  private UUID mine;
  private final List<UUID> extra = new ArrayList<>();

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
    for (UUID key : extra) {
      jdbc.update("delete from llm.provider_credentials where id = ?", key);
    }
    jdbc.update("delete from llm.ai_model_price where model = 'precio-tardio'");
  }

  private UUID credential(String scope, UUID owner) {
    return credential(scope, owner, TestOrganization.ID);
  }

  private UUID credential(String scope, UUID owner, UUID organization) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into llm.provider_credentials (id, provider_key, display_name, public_configuration,"
            + " secret_mask, created_by_user_id, state, scope, secret_source, secret_ref,"
            + " secret_version, owner_user_id, course_cohort_id, organization_id)"
            + " values (?, 'fake', ?, '{}'::jsonb, 'No necesita clave',"
            + " ?, 'ACTIVE', ?::llm.provider_credential_scope, 'VAULT', ?, 1, ?, ?, ?)",
        id, "Fondos " + id, TEACHER, scope, "tpi/g03/llm-providers/it/" + id, owner,
        "COURSE".equals(scope) ? COURSE : null, organization);
    return id;
  }

  private UUID extraKey(String scope, UUID owner) {
    UUID id = credential(scope, owner);
    extra.add(id);
    return id;
  }

  private void call(UUID credential, String cost) {
    callAt(credential, cost, Instant.now());
  }

  private void callAt(UUID credential, String cost, Instant at) {
    jdbc.update(
        "insert into llm.ai_call_log (occurred_at, organization_id, function_key, provider, model, domain,"
            + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd,"
            + " latency_ms, outcome, attempts, credential_id) values (?, ?::uuid, 'TUTOR', 'fake', 'm1',"
            + " 'tutor', ?, true, 100, 40, ?, 1, 'OK', 1, ?)",
        Timestamp.from(at), TestOrganization.ID, COURSE, new BigDecimal(cost), credential);
  }

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header(
            "X-Service-Scopes",
            "llm.golden-set.manage llm.consumption.read llm.consumption.write")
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

  private static MockHttpServletRequestBuilder topUp(UUID credential, String amount, String reason) {
    return admin(post(CREDENTIALS + "/" + credential + "/funds/top-ups"))
        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
        .content("{\"amount_usd\":\"" + amount + "\",\"reason\":\"" + reason + "\"}");
  }

  private static MockHttpServletRequestBuilder user(UUID user, String roles, MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "user").header("X-User-Id", user.toString())
        .header("X-User-Roles", roles).contentType(MediaType.APPLICATION_JSON);
  }

  private static String body(String amount) {
    return "{\"amount_usd\":\"" + amount + "\",\"reason\":\"recarga\"}";
  }

  private JsonNode item(JsonNode list, UUID credential) {
    for (JsonNode item : list.get("items")) {
      if (item.path("credential_id").asText(item.path("id").asText()).equals(credential.toString())) {
        return item;
      }
    }
    return null;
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
  @DisplayName("GET: lista las keys globales y las de curso, no las personales")
  void globalAndCourseKeysAreListedButNotThePersonalOnes() throws Exception {
    UUID course = extraKey("COURSE", null);

    var body = body(mvc.perform(admin(get(CREDENTIALS))).andExpect(status().isOk()));

    assertThat(body.has("page")).isFalse();
    assertThat(ids(body)).contains(global.toString(), course.toString()).doesNotContain(mine.toString());
    var key = item(body, global);
    assertThat(key.get("scope").asText()).isEqualTo("GLOBAL");
    assertThat(key.get("consumed_usd").asText()).isEqualTo("2.5000");
    assertThat(key.get("since").isNull()).isTrue();
    assertThat(item(body, course).get("course_cohort_id").asText()).isEqualTo(COURSE.toString());
  }

  @Test
  @DisplayName("GET: busca y pagina en servidor, mantiene el total y el orden solicitado")
  void credentialsCanBeSearchedSortedAndPaged() throws Exception {
    UUID second = extraKey("GLOBAL", null);
    String marker = "pr1397-" + UUID.randomUUID();
    jdbc.update("update llm.provider_credentials set display_name = ? where id = ?", marker + "-A", global);
    jdbc.update("update llm.provider_credentials set display_name = ? where id = ?", marker + "-B", second);

    var firstPage = body(mvc.perform(admin(get(CREDENTIALS).param("q", marker)
            .param("page", "0").param("size", "1").param("sort", "key-desc")))
        .andExpect(status().isOk()));

    var result = body(mvc.perform(admin(get(CREDENTIALS).param("q", marker)
            .param("page", "1").param("size", "1").param("sort", "key-desc")))
        .andExpect(status().isOk()));

    assertThat(result.get("items").size()).isEqualTo(1);
    assertThat(result.get("page").get("number").asInt()).isEqualTo(1);
    assertThat(result.get("page").get("size").asInt()).isEqualTo(1);
    assertThat(result.get("page").get("total_items").asLong()).isEqualTo(2);
    assertThat(result.get("page").get("total_pages").asLong()).isEqualTo(2);
    assertThat(ids(firstPage)).doesNotContain(ids(result).getFirst());
  }

  @Test
  @DisplayName("GET paginado: rechaza un sort desconocido y un page size fuera del limite")
  void pagedCredentialsValidateSortAndPageSize() throws Exception {
    mvc.perform(admin(get(CREDENTIALS).param("page", "0").param("size", "101")))
        .andExpect(status().isUnprocessableEntity());
    mvc.perform(admin(get(CREDENTIALS).param("sort", "secret-asc")))
        .andExpect(status().isUnprocessableEntity());
  }

  @Test
  @DisplayName("PUT funds corrige el saldo: el consumo se cuenta desde la corrección")
  void aCorrectionSetsTheBalanceAndCountsFromThen() throws Exception {
    var corrected = body(mvc.perform(declare(global, "10", "recarga")).andExpect(status().isOk()));
    call(global, "1.25000000");
    var later = body(mvc.perform(admin(get(CREDENTIALS))).andExpect(status().isOk()));

    assertThat(corrected.get("funded_usd").asText()).isEqualTo("10.0000");
    assertThat(corrected.get("consumed_usd").asText()).isEqualTo("0.0000");
    assertThat(corrected.get("last_movement").get("kind").asText()).isEqualTo("SET");
    assertThat(item(later, global).get("consumed_usd").asText()).isEqualTo("1.2500");
    assertThat(item(later, global).get("remaining_usd").asText()).isEqualTo("8.7500");
    assertThat(jdbc.queryForObject("select movement from llm.ai_provider_funds", String.class)).isEqualTo("SET");
  }

  @Test
  @DisplayName("POST top-ups suma una recarga al saldo y audita el movimiento")
  void aTopUpAddsToTheBalance() throws Exception {
    mvc.perform(declare(global, "10", "saldo actual")).andExpect(status().isOk());

    var topped = body(mvc.perform(topUp(global, "5", "recarga")).andExpect(status().isCreated()));

    assertThat(topped.get("funded_usd").asText()).isEqualTo("15.0000");
    assertThat(topped.get("last_movement").get("kind").asText()).isEqualTo("TOP_UP");
    assertThat(topped.get("last_movement").get("amount_usd").asText()).isEqualTo("5.0000");
    assertThat(jdbc.queryForObject("select count(*) from llm.audit_events where action ="
        + " 'consumption.credential-funds.top_up' and details::text like ?", Integer.class,
        "%" + global + "%")).isEqualTo(1);
    var zero = body(mvc.perform(topUp(global, "0", "nada")).andExpect(status().isUnprocessableEntity()));
    assertThat(zero.get("parameter").asText()).isEqualTo("amount_usd");
  }

  @Test
  @DisplayName("Una llamada guardada sin costo se estima con sus tokens y el primer precio del modelo")
  void aCallStoredWithoutCostIsEstimatedFromItsTokens() throws Exception {
    mvc.perform(declare(global, "1", "saldo")).andExpect(status().isOk());
    jdbc.update("insert into llm.ai_call_log (occurred_at, function_key, provider, model, domain,"
        + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd, latency_ms, outcome,"
        + " attempts, credential_id) values (?, 'TUTOR', 'fake', 'precio-tardio', 'tutor', ?, true, 1000, 500,"
        + " 0, 1, 'OK', 1, ?)", Timestamp.from(Instant.now()), COURSE, global);
    jdbc.update("insert into llm.ai_model_price (provider, model, usd_per_1k_input, usd_per_1k_output,"
        + " effective_from) values ('fake', 'precio-tardio', 0.002, 0.004, ?)",
        Timestamp.from(Instant.now().plusSeconds(60)));

    var body = body(mvc.perform(admin(get(CREDENTIALS))).andExpect(status().isOk()));

    // 1000 tokens de entrada a 0,002 y 500 de salida a 0,004 por cada 1000: 0,004 USD.
    assertThat(item(body, global).get("consumed_usd").asText()).isEqualTo("0.0040");
  }

  @Test
  @DisplayName("El gasto del período se cuenta por key y el proveedor suma el de sus keys")
  void thePeriodSpendingIsCountedPerKeyAndAddedUpPerProvider() throws Exception {
    UUID second = extraKey("GLOBAL", null);
    try {
      callAt(second, "1.00000000", Instant.parse("2020-02-28T23:59:00Z"));
      callAt(second, "0.75000000", Instant.parse("2020-03-05T10:00:00Z"));
      callAt(null, "0.25000000", Instant.parse("2020-03-31T23:00:00Z"));
      callAt(null, "4.00000000", Instant.parse("2020-04-01T00:00:00Z"));

      var credentials = body(mvc.perform(admin(get(CREDENTIALS).param("from", "2020-03-01").param("to", "2020-03-31")))
          .andExpect(status().isOk()));
      var providers = body(mvc.perform(admin(get("/api/llm/admin/consumption/providers")
              .param("from", "2020-03-01").param("to", "2020-03-31")))
          .andExpect(status().isOk()));

      assertThat(credentials.get("period").get("from").asText()).isEqualTo("2020-03-01");
      assertThat(credentials.get("period").get("to").asText()).isEqualTo("2020-03-31");
      assertThat(item(credentials, second).get("period_spent_usd").asText()).isEqualTo("0.7500");
      assertThat(item(credentials, second).get("consumed_usd").asText()).isEqualTo("1.7500");
      assertThat(item(credentials, global).get("period_spent_usd").asText()).isEqualTo("0.0000");
      JsonNode fake = null;
      for (JsonNode provider : providers.get("items")) {
        if ("fake".equals(provider.get("provider_key").asText())) {
          fake = provider;
        }
      }
      assertThat(providers.get("period").get("from").asText()).isEqualTo("2020-03-01");
      assertThat(fake).isNotNull();
      assertThat(fake.get("period_spent_usd").asText()).isEqualTo("0.7500");
      assertThat(fake.get("period_without_key_usd").asText()).isEqualTo("0.2500");
      assertThat(fake.get("without_key_usd").asText()).isEqualTo("13.2500");
    } finally {
      jdbc.update("delete from llm.ai_call_log where credential_id = ?", second);
    }
  }

  @Test
  @DisplayName("Sin fechas el gasto es del mes en curso; una fecha inválida es 422")
  void withoutDatesTheSpendingIsOfTheCurrentMonth() throws Exception {
    var credentials = body(mvc.perform(admin(get(CREDENTIALS))).andExpect(status().isOk()));

    assertThat(credentials.get("period").get("from").asText()).endsWith("-01");
    assertThat(item(credentials, global).get("period_spent_usd").asText()).isEqualTo("2.5000");
    mvc.perform(admin(get(CREDENTIALS).param("from", "nope"))).andExpect(status().isUnprocessableEntity());
    mvc.perform(admin(get("/api/llm/admin/consumption/providers").param("to", "2020-13-40")))
        .andExpect(status().isUnprocessableEntity());
  }

  @Test
  @DisplayName("Dos keys del mismo proveedor llevan su saldo; la carga por proveedor ya no cuenta")
  void twoKeysOfTheSameProviderKeepTheirOwnBalance() throws Exception {
    UUID second = extraKey("GLOBAL", null);
    UUID course = extraKey("COURSE", null);
    try {
      String key = UUID.randomUUID().toString();
      for (int replay = 0; replay < 2; replay++) {
        mvc.perform(admin(put(CREDENTIALS + "/" + global + "/funds"))
                .header(IDEMPOTENCY_KEY, key).content("{\"amount_usd\":\"10\",\"reason\":\"IT readiness\"}"))
            .andExpect(status().isOk());
      }
      mvc.perform(declare(second, "20", "IT readiness")).andExpect(status().isOk());
      mvc.perform(declare(course, "5", "key del curso")).andExpect(status().isOk());
      call(second, "1.00000000");
      var provider = body(mvc.perform(admin(put("/api/llm/admin/consumption/providers/fake/funds"))
              .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
              .content("{\"amount_usd\":\"100\",\"reason\":\"IT provider only\"}"))
          .andExpect(status().isOk()));

      assertThat(provider.get("funded_usd").asText()).isEqualTo("35.0000");
      assertThat(provider.get("consumed_usd").asText()).isEqualTo("1.0000");
      assertThat(provider.get("keys").asInt()).isGreaterThanOrEqualTo(3);
      assertThat(provider.get("without_key_usd").asText()).isEqualTo("9.0000");
      var credentials = body(mvc.perform(admin(get(CREDENTIALS))).andExpect(status().isOk()));
      assertThat(item(credentials, second).get("remaining_usd").asText()).isEqualTo("19.0000");
      assertThat(item(credentials, global).get("remaining_usd").asText()).isEqualTo("10.0000");
      assertThat(fundsRows()).isEqualTo(4);
    } finally {
      jdbc.update("delete from llm.ai_call_log where credential_id in (?, ?)", second, course);
      jdbc.update("delete from llm.ai_provider_funds where credential_id in (?, ?)", second, course);
    }
  }

  @Test
  @DisplayName("El admin no ve ni carga el saldo de una key personal; una key que no existe es 404")
  void aPersonalKeyIsNotTheAdminsToFund() throws Exception {
    mvc.perform(declare(mine, "5", "alta")).andExpect(status().isNotFound());
    mvc.perform(topUp(mine, "5", "alta")).andExpect(status().isNotFound());
    mvc.perform(declare(UUID.randomUUID(), "5", "alta")).andExpect(status().isNotFound());

    assertThat(fundsRows()).isZero();
  }

  @Test
  @DisplayName("El docente carga el saldo de su key personal y lo ve en su tarjeta; otro docente no")
  void aTeacherFundsTheirOwnKeyAndSeesItOnTheCard() throws Exception {
    String funds = "/api/llm/me/provider-credentials/" + mine + "/funds";
    mvc.perform(user(TEACHER, "PROFESSOR", put(funds)).header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
        .content(body("3"))).andExpect(status().isOk());
    mvc.perform(user(TEACHER, "PROFESSOR", post(funds + "/top-ups"))
        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString()).content(body("2"))).andExpect(status().isCreated());
    call(mine, "0.50000000");

    var cards = body(mvc.perform(user(TEACHER, "PROFESSOR", get("/api/llm/me/provider-credentials")))
        .andExpect(status().isOk()));

    var card = item(cards, mine);
    assertThat(card.get("funds").get("funded_usd").asText()).isEqualTo("5.0000");
    assertThat(card.get("funds").get("remaining_usd").asText()).isEqualTo("4.5000");
    mvc.perform(user(UUID.randomUUID(), "PROFESSOR", put(funds)).header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
        .content(body("3"))).andExpect(status().isNotFound());
  }

  @Test
  @DisplayName("La key personal con organización solo se ve y se fondea desde ella, y conserva saldo, corrección y consumo;"
      + " sin organización se ve desde cualquiera hasta que se asigne")
  void aPersonalKeyIsSeenAndFundedOnlyFromItsOwnOrganization() throws Exception {
    UUID otherOrganization = UUID.randomUUID();
    String funds = "/api/llm/me/provider-credentials/" + mine + "/funds";
    callAt(mine, "7.00000000", Instant.now().minusSeconds(3600));
    mvc.perform(inOrganization(TestOrganization.ID, put(funds)).header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
        .content(body("3"))).andExpect(status().isOk());
    mvc.perform(inOrganization(TestOrganization.ID, post(funds + "/top-ups"))
        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString()).content(body("2"))).andExpect(status().isCreated());
    call(mine, "0.50000000");

    var here = item(body(mvc.perform(inOrganization(TestOrganization.ID, get("/api/llm/me/provider-credentials")))
        .andExpect(status().isOk())), mine).get("funds");
    assertThat(here.get("funded_usd").asText()).isEqualTo("5.0000");
    assertThat(here.get("remaining_usd").asText()).isEqualTo("4.5000");
    assertThat(here.get("since").asText()).isNotBlank();
    // Desde otra organización la key no aparece y no se la puede fondear.
    var there = body(mvc.perform(inOrganization(otherOrganization, get("/api/llm/me/provider-credentials")))
        .andExpect(status().isOk()));
    assertThat(item(there, mine)).isNull();
    mvc.perform(inOrganization(otherOrganization, post(funds + "/top-ups"))
        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString()).content(body("2"))).andExpect(status().isNotFound());
    mvc.perform(inOrganization(otherOrganization, put(funds)).header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
        .content(body("3"))).andExpect(status().isNotFound());
    // El saldo no cambió por los intentos ajenos.
    var after = item(body(mvc.perform(inOrganization(TestOrganization.ID, get("/api/llm/me/provider-credentials")))
        .andExpect(status().isOk())), mine).get("funds");
    assertThat(after).isEqualTo(here);
    // Una key personal todavía sin organización se ve y se fondea desde cualquiera hasta que se asigne.
    UUID unassigned = credential("USER", TEACHER, null);
    extra.add(unassigned);
    String unassignedFunds = "/api/llm/me/provider-credentials/" + unassigned + "/funds";
    assertThat(item(body(mvc.perform(inOrganization(otherOrganization, get("/api/llm/me/provider-credentials")))
        .andExpect(status().isOk())), unassigned)).isNotNull();
    mvc.perform(inOrganization(otherOrganization, put(unassignedFunds))
        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString()).content(body("3"))).andExpect(status().isOk());
    // La key global sigue siendo solo de su organización.
    mvc.perform(declare(global, "10", "saldo de la organización")).andExpect(status().isOk());
    var foreign = body(mvc.perform(user(UUID.randomUUID(), "ADMIN", get(CREDENTIALS))
        .header("X-Organization-Id", otherOrganization.toString())).andExpect(status().isOk()));
    assertThat(ids(foreign)).doesNotContain(global.toString());
    mvc.perform(user(UUID.randomUUID(), "PROFESSOR", post(funds + "/top-ups")).header("X-Organization-Id",
        otherOrganization.toString()).header(IDEMPOTENCY_KEY, UUID.randomUUID().toString()).content(body("1")))
        .andExpect(status().isNotFound());
  }

  private static MockHttpServletRequestBuilder inOrganization(UUID organization, MockHttpServletRequestBuilder request) {
    return user(TEACHER, "PROFESSOR", request).header("X-Organization-Id", organization.toString());
  }

  @Test
  @DisplayName("El saldo de una key de curso lo carga el admin y el docente del curso lo ve en la tarjeta")
  void theAdminFundsACourseKeyAndTheTeacherSeesIt() throws Exception {
    UUID course = extraKey("COURSE", null);
    CURSOS_DEL_DOCENTE.add(COURSE);
    CURSOS_CON_PROFESSOR.add(COURSE);
    String funds = "/api/llm/courses/" + COURSE + "/provider-credentials/" + course + "/funds";
    mvc.perform(user(UUID.randomUUID(), "ADMIN", put(funds)).header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
        .content(body("7"))).andExpect(status().isOk());
    mvc.perform(user(TEACHER, "PROFESSOR", post(funds + "/top-ups"))
        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString()).content(body("1"))).andExpect(status().isForbidden());

    var cards = body(mvc.perform(user(TEACHER, "PROFESSOR",
        get("/api/llm/courses/" + COURSE + "/provider-credentials"))).andExpect(status().isOk()));

    assertThat(item(cards, course).get("funds").get("funded_usd").asText()).isEqualTo("7.0000");
    String other = "/api/llm/courses/" + UUID.randomUUID() + "/provider-credentials/" + course + "/funds";
    mvc.perform(user(UUID.randomUUID(), "ADMIN", put(other)).header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
        .content(body("7"))).andExpect(status().isNotFound());
  }

  @Test
  @DisplayName("La tarjeta de una key global en la pantalla del admin trae su saldo")
  void theGlobalCardShowsItsBalance() throws Exception {
    mvc.perform(declare(global, "10", "saldo")).andExpect(status().isOk());

    var cards = body(mvc.perform(admin(get("/api/llm/admin/provider-credentials"))).andExpect(status().isOk()));

    assertThat(item(cards, global).get("funds").get("funded_usd").asText()).isEqualTo("10.0000");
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
