package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Shared setup of {@link StudentKeyAssistantQuotaIT} (no daily step cap) and
 * {@link StudentKeyAssistantCreditsEnforceIT} (credits with the individual budget in ENFORCE): a course with
 * its system chain, a student key, the key policy, a simulated provider and the request of an assistant
 * step. They are two classes because ENFORCE changes the Spring context of everything that runs in it.
 */
@Import(StudentKeyAssistantIT.FixedStudentEndpointServedByWireMock.class)
abstract class StudentKeyAssistantQuotaFixture extends AbstractIntegrationIT {
  static final String STEPS = "/api/llm/assistant/steps";
  static final String STUDENT_SECRET = "sk-student-QUOTASECRET-0123456789abcdef";
  static final String SYSTEM_SECRET = "sk-system-QUOTASECRET-fedcba9876543210";
  static final String SOLUTION = "int total = values.stream().mapToInt(Integer::intValue).sum();";
  static final String CHAT = "/v1/chat/completions";
  static final String TRACE = "00-12345678901234567890123456789012-1234567890123456-01";
  protected static final UUID COURSE = UUID.fromString("21000000-0000-4000-8000-000000000001");

  /** Curso del fixture. Las subclases que activan economía usan uno propio para no compartir
   * el presupuesto del curso con las demás clases del mismo JVM.
   * @return el curso de la clase de test */
  protected UUID course() {
    return COURSE;
  }
  static final UUID SYSTEM_CREDENTIAL = UUID.fromString("21000000-0000-4000-8000-000000000002");
  static final UUID SYSTEM_DEPLOYMENT = UUID.fromString("21000000-0000-4000-8000-000000000003");
  static final UUID SYSTEM_PRICE = UUID.fromString("21000000-0000-4000-8000-000000000004");
  static final UUID PINNED_PRICE = UUID.fromString("21000000-0000-4000-8000-000000000006");
  static final UUID PINNED_DEPLOYMENT = UUID.fromString("21000000-0000-4000-8000-000000000005");
  static final WireMockServer PROVIDER = new WireMockServer(
      WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());

  final UUID student = UUID.randomUUID();
  UUID catalogOpenAi;
  final UUID studentCredential = UUID.randomUUID();
  final UUID attempt = UUID.randomUUID();
  @MockitoBean
  CourseMembershipPort memberships;

  static Map<String, String> systemConfiguration() {
    return Map.of("baseUrl", PROVIDER.baseUrl() + "/v1");
  }

  @BeforeAll
  static void startProvider() {
    if (!PROVIDER.isRunning()) {
      PROVIDER.start();
    }
    StudentKeyAssistantIT.servedBy = PROVIDER.baseUrl();
  }

  @AfterAll
  static void stopProvider() {
    PROVIDER.stop();
  }

  @BeforeEach
  void fixture() throws Exception {
    StudentKeyAssistantIT.servedBy = PROVIDER.baseUrl();
    PROVIDER.resetAll();
    when(memberships.membership(any(), any(), any())).thenReturn(
        new CourseMembershipPort.Membership("STUDENT", "ACTIVE", true, true));
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
        + " on conflict (course_id) do nothing", course(), TestOrganization.ID);
    var system = crypto.encrypt("{\"apiKey\":\"" + SYSTEM_SECRET + "\"}");
    // El WireMock se detiene al terminar cada clase y vuelve con otro puerto: la credencial del sistema
    // se refresca en cada clase para que su configuración pública siga apuntando al puerto vigente.
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)"
        + " values (?,?,'openai-compatible','Sistema cuota',?::jsonb,?,?,'sk-s...3210',?,'ACTIVE')"
        + " on conflict (id) do update set public_configuration = excluded.public_configuration,"
        + " encrypted_secrets = excluded.encrypted_secrets, secret_nonce = excluded.secret_nonce",
        TestOrganization.ID, SYSTEM_CREDENTIAL, json.writeValueAsString(systemConfiguration()),
        system.value(), system.nonce(), TEACHER);
    deployment(SYSTEM_DEPLOYMENT, "sys-model-quota");
    // El modelo fijado por el curso es del catálogo BYOK, no de una credencial de la organización.
    jdbc.update("delete from llm.model_deployments where id = ?", PINNED_DEPLOYMENT);
    ByokCatalogSeed.catalogModel(jdbc, PINNED_DEPLOYMENT, TEACHER, TestOrganization.ID, null, "openai-compatible",
        "{\"baseUrl\":\"https://api.openai.com/v1\"}", "pinned-model-quota");
    jdbc.update("insert into llm.ai_model_price(id,provider,model,usd_per_1k_input,usd_per_1k_output,"
        + "effective_from) values (?,'openai-compatible','sys-model-quota',0.001,0.002,'2026-01-01')"
        + " on conflict (id) do nothing", SYSTEM_PRICE);
    jdbc.update("insert into llm.ai_model_price(id,provider,model,usd_per_1k_input,usd_per_1k_output,"
        + "effective_from) values (?,'openai-compatible','pinned-model-quota',0.001,0.002,'2026-01-01')"
        + " on conflict (id) do nothing", PINNED_PRICE);
    for (String function : List.of("tutor", "code_agent")) {
      jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
          + " values (?,?,?) on conflict (course_cohort_id,function) do update set"
          + " model_deployment_id = excluded.model_deployment_id", course(), function, SYSTEM_DEPLOYMENT);
    }
    jdbc.update("insert into llm.course_ai_budget(course_cohort_id,version,total_usd,created_by)"
        + " values (?,1,10,?) on conflict (course_cohort_id,version) do nothing", course(), TEACHER);
    catalogOpenAi = ByokCatalogSeed.openAi(jdbc, TEACHER);
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    studentKeyAndPolicy();
    chat(SYSTEM_SECRET);
    chat(STUDENT_SECRET);
  }

  @AfterEach
  void cleanUp() {
    ByokCatalogSeed.withdraw(jdbc, catalogOpenAi);
    jdbc.update("delete from llm.assistant_turn_credential where student_id = ?", student);
    jdbc.update("delete from llm.assistant_usage_daily where learner_id = ?", student);
    jdbc.update("delete from llm.course_student_key_model where course_cohort_id = ?", course());
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course());
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);
    jdbc.update("delete from llm.byok_enabled_model where deployment_id = ?", PINNED_DEPLOYMENT);
    jdbc.update("delete from llm.model_deployments where id = ?", PINNED_DEPLOYMENT);
    ByokCatalogSeed.dropEmptyProviders(jdbc);
    jdbc.update("delete from llm.provider_credentials where id = ?", studentCredential);
  }

  // Fixtures

  void deployment(UUID id, String model) {
    jdbc.update("insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,"
        + "model_version,capabilities,evaluator_state) values (?,?,'openai-compatible','1',?,'1','{}'::jsonb,"
        + "'CANDIDATE') on conflict (id) do nothing", id, SYSTEM_CREDENTIAL, model);
  }

  void studentKeyAndPolicy() throws Exception {
    var secret = crypto.encrypt("{\"apiKey\":\"" + STUDENT_SECRET + "\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state,scope,"
        + "owner_user_id) values (?,?,'openai-compatible','Asistente OpenAI',?::jsonb,?,?,'sk-s...cdef',?,'ACTIVE',"
        + "'STUDENT',?)", TestOrganization.ID, studentCredential,
        json.writeValueAsString(Map.of("baseUrl", StudentKeyCatalog.OPENAI_BASE_URL)), secret.value(),
        secret.nonce(), student, student);
    jdbc.update("insert into llm.student_assistant_key(id,organization_id,student_id,provider,credential_id,"
        + "status,consent_version,consent_accepted_at,created_at)"
        + " values (?,?,?,'openai',?,'ACTIVE','byok-v1',now(),now())", UUID.randomUUID(), TestOrganization.ID,
        student, studentCredential);
    jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
        + "assessment_mode,updated_by,updated_at) values (?,?,'STUDENT_THEN_SYSTEM','SYSTEM_ONLY',?,now())"
        , TestOrganization.ID, course(), TEACHER);
    jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,function,"
        + "model_id,deployment_id,position) values (?,?,'openai','code_agent','pinned-model-quota',?,0)",
        TestOrganization.ID, course(), PINNED_DEPLOYMENT);
    jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,tutor_enabled,code_agent_enabled,"
        + "updated_by,updated_at,accepted_for_assisted_levels,accepted_by,accepted_at)"
        + " values (?,?,false,true,?,now(),true,?,now()) on conflict do nothing",
        TestOrganization.ID, PINNED_DEPLOYMENT, TEACHER, TEACHER);
  }

  void chat(String secret) throws Exception {
    String body = json.writeValueAsString(Map.of("choices",
        List.of(Map.of("message", Map.of("role", "assistant", "content", "Probá con un acumulador."),
            "finish_reason", "stop")), "usage", Map.of("prompt_tokens", 100, "completion_tokens", 20)));
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT)).atPriority(5)
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret))
        .willReturn(WireMock.aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody(body)));
  }

  // Requests

  String body(String keyMode, String turnId) throws Exception {
    Map<String, Object> context = new java.util.LinkedHashMap<>();
    context.put("attempt_id", attempt);
    context.put("student_id", student);
    context.put("course_id", course());
    context.put("attempt_mode", "PRACTICE");
    context.put("language", "java");
    context.put("turn_id", turnId);
    context.put("student_key_mode", keyMode);
    return json.writeValueAsString(Map.of("assistance", "ASSISTED", "expected_solution", SOLUTION,
        "messages", List.of(Map.of("role", "system", "content", "nota del IDE"),
            Map.of("role", "user", "content", "¿Cómo sumo una lista?")),
        "tools", List.of(), "attempt_context", context));
  }

  MockHttpServletRequestBuilder call(String body) {
    return post(STEPS).header("X-Principal-Type", "service").header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.assistant.step").header("Idempotency-Key", UUID.randomUUID().toString())
        .header("X-Organization-Id", TestOrganization.ID.toString())
        .header("X-Delegated-User", student.toString()).header("X-User-Roles", "STUDENT")
        .header("X-Request-Id", UUID.randomUUID().toString()).header("traceparent", TRACE)
        .contentType(MediaType.APPLICATION_JSON).content(body);
  }

  MockHttpServletResponse send(String body) throws Exception {
    return mvc.perform(call(body)).andReturn().getResponse();
  }

  JsonNode step(String keyMode, String turnId, int status) throws Exception {
    MockHttpServletResponse response = send(body(keyMode, turnId));
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    assertThat(response.getContentAsString()).doesNotContain(STUDENT_SECRET).doesNotContain(SYSTEM_SECRET);
    return json.readTree(response.getContentAsString());
  }

  int providerCalls(String secret) {
    return PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret))).size();
  }
}

/**
 * The assistant has no daily step cap, with the student key (BYOK) too, end to end against Postgres and a
 * simulated provider: a student runs more steps in a day than the old quota of ASSISTED (150), a legacy
 * counter left at the old cap refuses nothing, and two concurrent steps both pass.
 */
class StudentKeyAssistantQuotaIT extends StudentKeyAssistantQuotaFixture {
  /** Daily steps of ASSISTED under the removed quota. */
  private static final int OLD_ASSISTED_DAILY_CAP = 150;

  // No daily step cap

  /** Leaves the counter of the removed quota at {@code steps}, as a database migrated before the removal. */
  void legacyCounter(int steps) {
    jdbc.update("delete from llm.assistant_usage_daily where learner_id = ?", student);
    jdbc.update("insert into llm.assistant_usage_daily(organization_id, learner_id, assistance, usage_day, steps)"
        + " values (?, ?, 'ASSISTED', ?, ?)", TestOrganization.ID, student, LocalDate.now(ZoneOffset.UTC), steps);
  }

  int legacyCounter() {
    return jdbc.queryForObject("select coalesce(sum(steps), 0) from llm.assistant_usage_daily where learner_id = ?",
        Integer.class, student);
  }

  int recordedSteps() {
    return jdbc.queryForObject("select count(*) from llm.assistant_step s join llm.assistant_turn t"
        + " on t.id = s.turn_id where t.learner_id = ? and s.status = 'COMPLETED'", Integer.class, student);
  }

  @Test
  void aStudentRunsMoreStepsInADayThanTheOldQuotaAllowed() throws Exception {
    int steps = OLD_ASSISTED_DAILY_CAP + 250;

    for (int i = 0; i < steps; i++) {
      MockHttpServletResponse response = send(body("STUDENT_THEN_SYSTEM", "turn-" + i));
      assertThat(response.getStatus()).as("step %s: %s", i, response.getContentAsString()).isEqualTo(200);
    }

    assertThat(recordedSteps()).isEqualTo(steps);
    assertThat(providerCalls(STUDENT_SECRET)).isEqualTo(steps);
    assertThat(providerCalls(SYSTEM_SECRET)).isZero();
  }

  @Test
  void aLegacyCounterAtTheOldCapRefusesNothingAndIsNoLongerWritten() throws Exception {
    legacyCounter(OLD_ASSISTED_DAILY_CAP);

    JsonNode answer = step("STUDENT_ONLY", "turn-1", 200);

    assertThat(answer.get("credential_scope").asText()).isEqualTo("STUDENT");
    assertThat(answer.get("model").asText()).isEqualTo("pinned-model-quota");
    assertThat(providerCalls(STUDENT_SECRET)).isEqualTo(1);
    assertThat(legacyCounter()).as("the removed quota is not counted any more").isEqualTo(OLD_ASSISTED_DAILY_CAP);
    assertThat(jdbc.queryForObject("select status from llm.student_assistant_key where student_id = ?",
        String.class, student)).isEqualTo("ACTIVE");
  }

  @Test
  void aStudentCallKeepsItsScopeInTheLogWhenTheKeyIsDeletedRightAfterTheProviderAnswers() throws Exception {
    // El alcance viaja con la invocación: no se lee de provider_credentials al escribir el log.
    java.util.concurrent.atomic.AtomicBoolean armed = new java.util.concurrent.atomic.AtomicBoolean(true);
    com.github.tomakehurst.wiremock.http.RequestListener deleteTheKey = (request, response) -> {
      if (armed.get() && ("Bearer " + STUDENT_SECRET).equals(request.getHeader("Authorization"))) {
        jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);
        jdbc.update("delete from llm.provider_credentials where id = ?", studentCredential);
      }
    };
    PROVIDER.addMockServiceRequestListener(deleteTheKey);
    try {
      JsonNode answer = step("STUDENT_ONLY", "turn-scope", 200);
      assertThat(answer.get("credential_scope").asText()).isEqualTo("STUDENT");
    } finally {
      armed.set(false);
    }
    await().atMost(java.time.Duration.ofSeconds(10)).untilAsserted(() ->
        assertThat(jdbc.queryForList("select credential_scope::text from llm.ai_call_log where credential_id = ?",
            String.class, studentCredential)).isNotEmpty().containsOnly("STUDENT"));
  }

  @Test
  void twoConcurrentStepsAtTheOldCapBothPass() throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      for (int round = 0; round < 3; round++) {
        legacyCounter(OLD_ASSISTED_DAILY_CAP - 1);
        PROVIDER.resetRequests();
        CountDownLatch go = new CountDownLatch(1);
        int attemptNumber = round;
        List<Future<Integer>> results = List.of("turn-a" + attemptNumber, "turn-b" + attemptNumber).stream()
            .map(turn -> pool.submit(() -> {
              String request = body("STUDENT_THEN_SYSTEM", turn);
              go.await();
              return send(request).getStatus();
            })).toList();
        go.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> result : results) {
          statuses.add(result.get(30, TimeUnit.SECONDS));
        }

        assertThat(statuses).as("round %s", round).containsExactly(200, 200);
        assertThat(providerCalls(STUDENT_SECRET)).as("round %s", round).isEqualTo(2);
        assertThat(providerCalls(SYSTEM_SECRET)).as("round %s", round).isZero();
      }
    } finally {
      pool.shutdownNow();
    }
  }

}

/**
 * Los créditos de la plataforma y la key del alumno (BYOK), con el presupuesto individual en ENFORCE para el
 * curso de la prueba: el saldo y las reservas de una cuenta existente se mueven con un paso de la key del
 * sistema y no cambian con un paso de la key del alumno.
 */
class StudentKeyAssistantCreditsEnforceIT extends StudentKeyAssistantQuotaFixture {
  /** Curso propio: si compartiera el del fixture de cuota, consumiría el mismo presupuesto. */
  private static final UUID ENFORCE_COURSE = UUID.fromString("21000000-0000-4000-8000-000000000007");

  @Override
  protected UUID course() {
    return ENFORCE_COURSE;
  }

  /** El presupuesto individual en ENFORCE para el curso de la prueba, con el precio de su modelo. */
  @DynamicPropertySource
  static void economicProperties(DynamicPropertyRegistry registry) {
    String prefix = "llm.gateway.economy.";
    registry.add(prefix + "observation-enabled", () -> true);
    registry.add(prefix + "charging-enabled", () -> true);
    registry.add(prefix + "balance-protection-enabled", () -> true);
    registry.add(prefix + "recovery-enabled", () -> true);
    registry.add(prefix + "recovery-delay-ms", () -> 3600000);
    registry.add(prefix + "enabled-functions", () -> "TUTOR");
    registry.add(prefix + "individual.mode", () -> "ENFORCE");
    registry.add(prefix + "individual.initial-allocation-usd", () -> "1.0000");
    registry.add(prefix + "individual.activation.cutoff", () -> "2026-01-01T00:00:00Z");
    registry.add(prefix + "individual.activation.reference", () -> "synthetic-prospective-cutover");
    registry.add(prefix + "individual.activation.cohorts[0]", ENFORCE_COURSE::toString);
    registry.add(prefix + "individual.prices[0].deployment-id", SYSTEM_DEPLOYMENT::toString);
    registry.add(prefix + "individual.prices[0].credential-id", SYSTEM_CREDENTIAL::toString);
    registry.add(prefix + "individual.prices[0].configuration-sha256", () ->
        ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostQuotes
            .configurationFingerprint(systemConfiguration()));
    registry.add(prefix + "individual.prices[0].price-source", () -> "ai_model_price:" + SYSTEM_PRICE);
    registry.add(prefix + "individual.prices[0].limits.max-input-tokens", () -> 20000);
    registry.add(prefix + "individual.prices[0].limits.max-output-tokens", () -> 4096);
    registry.add(prefix + "individual.prices[0].limits.token-bound", () -> "BYTE_BPE");
  }

  // Credits

  /** Saldo y reservas de la cuenta de créditos del alumno, tal como las ve la vista de la cuenta. */
  record Account(BigDecimal allocated, BigDecimal settled, BigDecimal reserved, BigDecimal committed,
      long entries, long requests, long operations) { }

  Account account() {
    return jdbc.queryForObject("select (select coalesce(sum(a.allocated_usd), 0) from llm.student_ai_allocation a"
        + " where a.course_cohort_id = u.course_cohort_id and a.student_id = u.student_id) allocated,"
        + " u.settled_usd, u.reserved_usd, u.committed_usd,"
        + " (select count(*) from llm.gateway_economic_entries e where e.account_id = u.account_id) entries,"
        + " (select count(*) from llm.gateway_economic_requests r where r.account_id = u.account_id) requests,"
        + " (select count(*) from llm.gateway_economic_operations o where o.account_id = u.account_id) operations"
        + " from llm.gateway_economic_account_usage u where u.course_cohort_id = ? and u.student_id = ?",
        (rows, number) -> new Account(rows.getBigDecimal("allocated"), rows.getBigDecimal("settled_usd"),
            rows.getBigDecimal("reserved_usd"), rows.getBigDecimal("committed_usd"), rows.getLong("entries"),
            rows.getLong("requests"), rows.getLong("operations")), course(), student);
  }

  /**
   * Con el presupuesto individual en ENFORCE, un paso con la key del sistema abre la cuenta del alumno,
   * le reserva y le descuenta; un paso con su propia key no cambia su saldo ni sus reservas: el alumno
   * paga la llamada con su key, no con los créditos de la plataforma.
   */
  @Test
  void aStudentKeyStepDoesNotChangeTheBalanceNorTheReservationsOfAnExistingAccountInEnforce() throws Exception {
    // The account exists with its balance: a platform step opens it and spends from it.
    step("SYSTEM_ONLY", null, 200);
    Account before = account();
    assertThat(before.allocated()).as("the account has an allocation").isPositive();
    assertThat(before.settled()).as("the platform step was charged").isPositive();
    assertThat(before.reserved()).as("nothing is left reserved after the step").isEqualByComparingTo("0");
    assertThat(before.operations() + before.requests() + before.entries()).isPositive();

    JsonNode answer = step("STUDENT_ONLY", "turn-1", 200);

    assertThat(answer.get("credential_scope").asText()).isEqualTo("STUDENT");
    assertThat(providerCalls(STUDENT_SECRET)).isEqualTo(1);
    assertThat(account()).as("balance and reservations before and after a student-key step").isEqualTo(before);
    // And the control: the same account does move with the platform key.
    step("SYSTEM_ONLY", null, 200);
    Account after = account();
    assertThat(after.settled()).isGreaterThan(before.settled());
    assertThat(after.entries()).isGreaterThan(before.entries());
    assertThat(after.reserved()).isEqualByComparingTo("0");
    assertThat(providerCalls(SYSTEM_SECRET)).isEqualTo(2);
  }
}
