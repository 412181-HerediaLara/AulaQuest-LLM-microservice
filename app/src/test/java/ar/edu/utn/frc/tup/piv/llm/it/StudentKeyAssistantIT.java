package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** El asistente del IDE con la key propia del alumno (BYOK), de punta a punta contra Postgres y un
 * proveedor simulado con WireMock: qué credencial elige cada turno, que se fija para todo el turno,
 * qué pasa cuando la key falla y que la key no sale nunca en una respuesta ni en un log. */
class StudentKeyAssistantIT extends AbstractIntegrationIT {
  private static final String STEPS = "/api/llm/assistant/steps";
  private static final String STUDENT_SECRET = "sk-student-RAWSECRET-0123456789abcdef";
  private static final String SYSTEM_SECRET = "sk-system-RAWSECRET-fedcba9876543210";
  private static final String SOLUTION = "int total = values.stream().mapToInt(Integer::intValue).sum();";
  private static final String CHAT = "/v1/chat/completions";
  private static final WireMockServer PROVIDER = new WireMockServer(
      WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());

  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private UUID attempt = UUID.randomUUID();
  @Value("${llm.assistant.daily-steps.assisted:150}")
  private int assistedDailyCap;
  private final UUID systemCredential = UUID.randomUUID();
  private final UUID systemDeployment = UUID.randomUUID();
  private final UUID pinnedDeployment = UUID.randomUUID();
  private final UUID tutorDeployment = UUID.randomUUID();
  private final UUID studentCredential = UUID.randomUUID();
  private ListAppender<ILoggingEvent> logs;

  @BeforeAll
  static void startProvider() {
    PROVIDER.start();
  }

  @AfterAll
  static void stopProvider() {
    PROVIDER.stop();
  }

  @BeforeEach
  void fixture() throws Exception {
    PROVIDER.resetAll();
    logs = new ListAppender<>();
    logs.start();
    ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).addAppender(logs);
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
        + " on conflict (course_id) do nothing", course, TestOrganization.ID);
    systemChain();
    studentKey("ACTIVE", null);
    policy("STUDENT_THEN_SYSTEM");
    chat(SYSTEM_SECRET, 200, "Pensá en recorrer la lista y acumular.");
    chat(STUDENT_SECRET, 200, "Probá con un acumulador.");
  }

  @AfterEach
  void cleanUp() {
    ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).detachAppender(logs);
    jdbc.update("delete from llm.assistant_turn_credential where student_id = ?", student);
    jdbc.update("delete from llm.assistant_usage_daily where learner_id = ?", student);
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);
    jdbc.update("delete from llm.ai_call_log where user_id = ?", student);
    jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", course);
    jdbc.update("delete from llm.byok_enabled_model where deployment_id in (?, ?)", pinnedDeployment,
        tutorDeployment);
    jdbc.update("delete from llm.model_deployments where id in (?, ?, ?)", systemDeployment, pinnedDeployment,
        tutorDeployment);
    jdbc.update("delete from llm.provider_credentials where id in (?, ?)", systemCredential, studentCredential);
    jdbc.update("delete from llm.course_organizations where course_id = ?", course);
  }

  // Fixtures

  private void systemChain() throws Exception {
    var secret = crypto.encrypt("{\"apiKey\":\"" + SYSTEM_SECRET + "\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)"
        + " values (?,?,'openai-compatible',?,?::jsonb,?,?,'sk-s...3210',?,'ACTIVE')",
        TestOrganization.ID, systemCredential, "Sistema " + systemCredential, providerConfiguration(),
        secret.value(), secret.nonce(), TEACHER);
    deployment(systemDeployment, "sys-model");
    deployment(pinnedDeployment, "pinned-model");
    deployment(tutorDeployment, "tutor-model");
    for (String function : List.of("tutor", "code_agent")) {
      jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
          + " values (?,?,?)", course, function, systemDeployment);
    }
  }

  private void deployment(UUID id, String model) {
    jdbc.update("insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,"
        + "model_version,capabilities,evaluator_state) values (?,?,'openai-compatible','1',?,'1','{}'::jsonb,"
        + "'CANDIDATE')", id, systemCredential, model);
  }

  private void studentKey(String status, String reason) throws Exception {
    var secret = crypto.encrypt("{\"apiKey\":\"" + STUDENT_SECRET + "\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state,scope,"
        + "owner_user_id) values (?,?,'openai-compatible','Asistente OpenAI',?::jsonb,?,?,'sk-s...cdef',?,'ACTIVE',"
        + "'STUDENT',?)", TestOrganization.ID, studentCredential, providerConfiguration(), secret.value(),
        secret.nonce(), student, student);
    jdbc.update("insert into llm.student_assistant_key(id,organization_id,student_id,provider,credential_id,"
        + "status,last_failure_reason,last_failure_at,consent_version,consent_accepted_at,created_at)"
        + " values (?,?,?,'openai',?,?,?,?,'byok-v1',now(),now())", UUID.randomUUID(), TestOrganization.ID, student,
        studentCredential, status, reason, reason == null ? null : java.sql.Timestamp.from(Instant.now()));
  }

  private String providerConfiguration() throws Exception {
    return json.writeValueAsString(Map.of("baseUrl", PROVIDER.baseUrl() + "/v1"));
  }

  private void policy(String mode) {
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
        + "assessment_mode,updated_by,updated_at) values (?,?,?,'SYSTEM_ONLY',?,now())",
        TestOrganization.ID, course, mode, TEACHER);
    // The course pins one model per provider and function; the admin enabled each for BYOK.
    jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,function,"
        + "model_id,deployment_id,position) values (?,?,'openai','code_agent','pinned-model',?,0)",
        TestOrganization.ID, course, pinnedDeployment);
    jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,function,"
        + "model_id,deployment_id,position) values (?,?,'openai','tutor','tutor-model',?,0)",
        TestOrganization.ID, course, tutorDeployment);
    jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,tutor_enabled,code_agent_enabled,"
        + "updated_by,updated_at) values (?,?,false,true,?,now()) on conflict do nothing",
        TestOrganization.ID, pinnedDeployment, TEACHER);
    jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,tutor_enabled,code_agent_enabled,"
        + "updated_by,updated_at) values (?,?,true,false,?,now()) on conflict do nothing",
        TestOrganization.ID, tutorDeployment, TEACHER);
  }

  private void chat(String secret, int status, String content) throws Exception {
    String body = status == 200 ? json.writeValueAsString(Map.of("choices",
        List.of(Map.of("message", Map.of("role", "assistant", "content", content), "finish_reason", "stop")),
        "usage", Map.of("prompt_tokens", 100, "completion_tokens", 20)))
        : "{\"error\":{\"message\":\"Incorrect API key provided: " + secret + "\"}}";
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT)).atPriority(status == 200 ? 5 : 1)
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret))
        .willReturn(WireMock.aResponse().withStatus(status).withHeader("Content-Type", "application/json")
            .withBody(body)));
    if (status == 200) {
      PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT)).atPriority(4)
          .withHeader("Authorization", WireMock.equalTo("Bearer " + secret))
          .withRequestBody(WireMock.containing("\"stream\":true"))
          .willReturn(WireMock.aResponse().withHeader("Content-Type", "text/event-stream")
              .withBody(sse(content))));
    }
  }

  // Respuesta en streaming de un proveedor compatible con OpenAI.
  private String sse(String content) throws Exception {
    String delta = json.writeValueAsString(Map.of("choices",
        List.of(Map.of("index", 0, "delta", Map.of("content", content)))));
    String end = json.writeValueAsString(Map.of("choices",
        List.of(Map.of("index", 0, "delta", Map.of(), "finish_reason", "stop")),
        "usage", Map.of("prompt_tokens", 100, "completion_tokens", 20)));
    String separator = String.valueOf((char) 10).repeat(2);
    return "data: " + delta + separator + "data: " + end + separator + "data: [DONE]" + separator;
  }

  // Un fallo del proveedor con la key del alumno gana (prioridad 1) sobre la respuesta buena.
  private void providerFails(int status) throws Exception {
    chat(STUDENT_SECRET, status, "");
  }

  // Requests

  private String body(String assistance, String attemptMode, String turnId, String keyMode) throws Exception {
    Map<String, Object> context = new java.util.LinkedHashMap<>();
    context.put("attempt_id", attempt);
    context.put("student_id", student);
    context.put("course_id", course);
    context.put("attempt_mode", attemptMode);
    context.put("language", "java");
    context.put("turn_id", turnId);
    context.put("student_key_mode", keyMode);
    return json.writeValueAsString(Map.of("assistance", assistance, "expected_solution", SOLUTION,
        "messages", List.of(Map.of("role", "system", "content", "nota del IDE"),
            Map.of("role", "user", "content", "¿Cómo sumo una lista?")),
        "tools", List.of(), "attempt_context", context));
  }

  private MockHttpServletRequestBuilder call(String body) {
    return post(STEPS).header("X-Principal-Type", "service").header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.assistant.step").header("Idempotency-Key", UUID.randomUUID().toString())
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }

  private MockHttpServletResponse json(String body) throws Exception {
    return mvc.perform(call(body)).andReturn().getResponse();
  }

  private JsonNode step(String body, int status) throws Exception {
    MockHttpServletResponse response = json(body);
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    assertThat(response.getContentAsString()).doesNotContain(STUDENT_SECRET).doesNotContain(SYSTEM_SECRET);
    return json.readTree(response.getContentAsString());
  }

  private JsonNode practice(String turn) throws Exception {
    return step(body("ASSISTED", "PRACTICE", turn, "STUDENT_THEN_SYSTEM"), 200);
  }

  private String stream(String body) throws Exception {
    MvcResult started = mvc.perform(call(body).accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(request().asyncStarted()).andReturn();
    started.getAsyncResult(10000);
    String events = mvc.perform(asyncDispatch(started)).andReturn().getResponse().getContentAsString();
    assertThat(events).doesNotContain(STUDENT_SECRET).doesNotContain(SYSTEM_SECRET);
    return events;
  }

  // Provider side

  private List<LoggedRequest> calls(String secret) {
    return PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret)));
  }

  // The classifier logs its own row for the student: the scopes of every call of the step.
  private List<String> scopesLogged() {
    return jdbc.queryForList("select credential_scope from llm.ai_call_log where user_id = ?", String.class,
        student);
  }

  private int turnRows() {
    return jdbc.queryForObject("select count(*) from llm.assistant_turn_credential where student_id = ?",
        Integer.class, student);
  }

  private String turnScope(String turn) {
    return jdbc.queryForObject("select credential_scope from llm.assistant_turn_credential"
        + " where student_id = ? and turn_id = ?", String.class, student, turn);
  }

  private Map<String, Object> keyRow() {
    return jdbc.queryForMap("select status, last_failure_reason, last_used_at from llm.student_assistant_key"
        + " where student_id = ?", student);
  }

  // Tests: when the student key does not apply

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "ASSESSMENT", "EXAM", "practice", "Practice", "TRAINING"})
  void onlyAnExactPracticeAttemptCanUseTheStudentKey(String attemptMode) throws Exception {
    JsonNode answer = step(body("ASSISTED", attemptMode, "turn-1", "STUDENT_THEN_SYSTEM"), 200);

    assertThat(answer.get("credential_scope").asText()).isEqualTo("SYSTEM");
    assertThat(calls(STUDENT_SECRET)).isEmpty();
    assertThat(calls(SYSTEM_SECRET)).hasSize(1);
    assertThat(turnRows()).isZero();
  }

  @Test
  void theSocraticTutorUsesTheStudentKeyWithTheModelPinnedForTheTutorAndAskAndAgentTheOneForTheCodeAgent()
      throws Exception {
    JsonNode socratic = step(body("SOCRATIC_TUTOR", "PRACTICE", "turn-1", "STUDENT_ONLY"), 200);
    JsonNode ask = step(body("ASSISTED", "PRACTICE", "turn-2", "STUDENT_ONLY"), 200);
    JsonNode agent = step(body("AGENT", "PRACTICE", "turn-3", "STUDENT_ONLY"), 200);

    assertThat(socratic.get("credential_scope").asText()).isEqualTo("STUDENT");
    assertThat(socratic.get("model").asText()).isEqualTo("tutor-model");
    assertThat(ask.get("model").asText()).isEqualTo("pinned-model");
    assertThat(agent.get("model").asText()).isEqualTo("pinned-model");
    assertThat(calls(SYSTEM_SECRET)).isEmpty();
    assertThat(turnRows()).isEqualTo(3);
  }

  @ParameterizedTest
  @ValueSource(strings = {"STUDENT_THEN_SYSTEM", "STUDENT_ONLY"})
  void aPracticeWithAStudentModeAndNoTurnIdIs422AndNeverFallsToTheSystem(String keyMode) throws Exception {
    for (String turnId : new String[] {null, "", "  "}) {
      JsonNode problem = step(body("ASSISTED", "PRACTICE", turnId, keyMode), 422);

      assertThat(problem.toString()).contains("attempt_context.turn_id");
    }
    assertThat(PROVIDER.getAllServeEvents()).isEmpty();
    assertThat(turnRows()).isZero();
  }

  @Test
  void withoutAStudentModeATurnIdIsNotNeededAndNothingIsWritten() throws Exception {
    JsonNode answer = step(body("ASSISTED", "PRACTICE", null, "SYSTEM_ONLY"), 200);

    assertThat(answer.get("credential_scope").asText()).isEqualTo("SYSTEM");
    assertThat(calls(STUDENT_SECRET)).isEmpty();
    assertThat(turnRows()).isZero();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"SYSTEM_ONLY", "student_only", "ANYTHING"})
  void aFrozenModeThatIsNotAStudentModeFailsClosedToTheSystem(String keyMode) throws Exception {
    JsonNode answer = step(body("ASSISTED", "PRACTICE", "turn-1", keyMode), 200);

    assertThat(answer.get("credential_scope").asText()).isEqualTo("SYSTEM");
    assertThat(calls(STUDENT_SECRET)).isEmpty();
    assertThat(turnRows()).isZero();
  }

  @Test
  void aTurnIdLongerThan128CharactersIsRejected() throws Exception {
    step(body("ASSISTED", "PRACTICE", "t".repeat(129), "STUDENT_THEN_SYSTEM"), 422);

    assertThat(PROVIDER.getAllServeEvents()).isEmpty();
  }

  @Test
  void aDeletedPolicyIsAnImmediateKillSwitchForTheNextTurn() throws Exception {
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);

    assertThat(practice("turn-1").get("credential_scope").asText()).isEqualTo("SYSTEM");
    assertThat(calls(STUDENT_SECRET)).isEmpty();
  }

  @Test
  void aSystemOnlyPolicyIsAnImmediateKillSwitchForTheNextTurn() throws Exception {
    policy("SYSTEM_ONLY");

    assertThat(practice("turn-1").get("credential_scope").asText()).isEqualTo("SYSTEM");
    assertThat(calls(STUDENT_SECRET)).isEmpty();
  }

  @Test
  void withoutAPolicyTheStepIsTheSameAsBeforeWithOnlyAdditiveFields() throws Exception {
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);

    JsonNode answer = step(body("ASSISTED", "PRACTICE", null, null), 200);

    assertThat(answer.fieldNames()).toIterable().containsExactlyInAnyOrder("step_id", "content", "code_fragments",
        "tool_calls", "intent_label", "finish_reason", "usage", "provider", "model", "credential_scope");
    assertThat(answer.get("model").asText()).isEqualTo("sys-model");
    assertThat(answer.get("usage").get("model").asText()).isEqualTo("sys-model");
    LoggedRequest sent = calls(SYSTEM_SECRET).getFirst();
    assertThat(sent.getBodyAsString()).doesNotContain("\"store\"");
    assertThat(json.readTree(sent.getBodyAsString()).get("model").asText()).isEqualTo("sys-model");
    assertThat(scopesLogged()).isNotEmpty().doesNotContain("STUDENT");
  }

  // Tests: the student key

  @Test
  void aPracticeTurnWithAKeyAndAPolicyUsesTheStudentKeyAndThePinnedModelWithoutStorage() throws Exception {
    JsonNode answer = practice("turn-1");

    assertThat(answer.get("credential_scope").asText()).isEqualTo("STUDENT");
    assertThat(answer.get("model").asText()).isEqualTo("pinned-model");
    assertThat(answer.get("provider").asText()).isNotBlank();
    assertThat(answer.get("usage").get("model").asText()).isEqualTo("pinned-model");
    assertThat(calls(SYSTEM_SECRET)).isEmpty();
    assertThat(calls(STUDENT_SECRET)).hasSize(1);
    JsonNode sent = json.readTree(calls(STUDENT_SECRET).getFirst().getBodyAsString());
    assertThat(sent.get("store").isBoolean()).isTrue();
    assertThat(sent.get("store").asBoolean()).isFalse();
    assertThat(sent.get("model").asText()).isEqualTo("pinned-model");
    assertThat(turnScope("turn-1")).isEqualTo("STUDENT");
    assertThat(keyRow().get("last_used_at")).isNotNull();
  }

  @Test
  void theExpectedSolutionNeverTravelsToTheProvider() throws Exception {
    practice("turn-1");
    step(body("ASSISTED", "ASSESSMENT", "turn-2", "SYSTEM_ONLY"), 200);

    assertThat(PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT)))).hasSize(2)
        .allSatisfy(sent -> assertThat(sent.getBodyAsString()).doesNotContain(SOLUTION).doesNotContain("mapToInt"));
  }

  @Test
  void aStudentCallConsumesNoPlatformCredits() throws Exception {
    practice("turn-1");

    assertThat(scopesLogged()).contains("STUDENT");
    assertThat(jdbc.queryForObject("select count(*) from llm.gateway_economic_accounts where student_id = ?",
        Integer.class, student)).isZero();
  }

  @Test
  void theCredentialIsFixedForTheWholeTurnAndTheNextTurnDecidesAgain() throws Exception {
    practice("turn-1");
    policy("SYSTEM_ONLY");
    jdbc.update("update llm.student_assistant_key set status = 'FAILING', last_failure_reason = 'STUDENT_KEY_INVALID',"
        + " last_failure_at = now() where student_id = ?", student);

    JsonNode second = practice("turn-1");

    assertThat(second.get("credential_scope").asText()).isEqualTo("STUDENT");
    assertThat(calls(STUDENT_SECRET)).hasSize(2);
    assertThat(calls(SYSTEM_SECRET)).isEmpty();
    assertThat(turnRows()).isEqualTo(1);
    assertThat(practice("turn-2").get("credential_scope").asText()).isEqualTo("SYSTEM");
  }

  @Test
  void aKeyThatFailsMidTurnReturnsTheReasonWithoutFallingBackAndTheNextTurnFollowsTheMode() throws Exception {
    practice("turn-1");
    providerFails(401);

    JsonNode failure = step(body("ASSISTED", "PRACTICE", "turn-1", "STUDENT_THEN_SYSTEM"), 424);

    assertThat(failure.get("code").asText()).isEqualTo("LLM_STUDENT_KEY");
    assertThat(failure.get("reason").asText()).isEqualTo("STUDENT_KEY_INVALID");
    assertThat(failure.get("next_turn_source").asText()).isEqualTo("SYSTEM");
    assertThat(failure.has("fallback_next_turn")).isFalse();
    assertThat(failure.toString()).doesNotContain("Incorrect API key");
    assertThat(calls(SYSTEM_SECRET)).isEmpty();
    assertThat(keyRow().get("status")).isEqualTo("FAILING");
    assertThat(keyRow().get("last_failure_reason")).isEqualTo("STUDENT_KEY_INVALID");
    assertThat(practice("turn-2").get("credential_scope").asText()).isEqualTo("SYSTEM");
    JsonNode strict = step(body("ASSISTED", "PRACTICE", "turn-3", "STUDENT_ONLY"), 424);
    assertThat(strict.get("reason").asText()).isEqualTo("STUDENT_KEY_INVALID");
    assertThat(strict.get("next_turn_source").asText()).isEqualTo("NONE");
  }

  @Test
  void aKeyWithoutQuotaIs424NeverTooManyRequestsAndIsMarkedFailing() throws Exception {
    providerFails(429);

    JsonNode failure = step(body("ASSISTED", "PRACTICE", "turn-1", "STUDENT_ONLY"), 424);

    assertThat(failure.get("reason").asText()).isEqualTo("STUDENT_KEY_QUOTA");
    assertThat(failure.get("next_turn_source").asText()).isEqualTo("NONE");
    assertThat(keyRow().get("status")).isEqualTo("FAILING");
    assertThat(keyRow().get("last_failure_reason")).isEqualTo("STUDENT_KEY_QUOTA");
  }

  @Test
  void aProviderOutageIsRecordedButKeepsTheKeyActive() throws Exception {
    providerFails(503);

    JsonNode failure = step(body("ASSISTED", "PRACTICE", "turn-1", "STUDENT_THEN_SYSTEM"), 424);

    assertThat(failure.get("reason").asText()).isEqualTo("STUDENT_KEY_FAILED");
    assertThat(failure.get("next_turn_source").asText()).isEqualTo("SYSTEM");
    assertThat(keyRow().get("status")).isEqualTo("ACTIVE");
    assertThat(keyRow().get("last_failure_reason")).isEqualTo("STUDENT_KEY_FAILED");
  }

  @Test
  void aStudentOnlyCourseWithoutAKeyAsksForIt() throws Exception {
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);

    JsonNode failure = step(body("ASSISTED", "PRACTICE", "turn-1", "STUDENT_ONLY"), 424);

    assertThat(failure.get("reason").asText()).isEqualTo("STUDENT_KEY_REQUIRED");
    assertThat(failure.get("next_turn_source").asText()).isEqualTo("NONE");
    assertThat(PROVIDER.getAllServeEvents()).isEmpty();
  }

  @Test
  void aFixedTurnWhoseKeyWasDeletedAsksForItInsteadOfSwitchingToTheSystem() throws Exception {
    practice("turn-1");
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);

    JsonNode failure = step(body("ASSISTED", "PRACTICE", "turn-1", "STUDENT_THEN_SYSTEM"), 424);

    assertThat(failure.get("reason").asText()).isEqualTo("STUDENT_KEY_CHANGED");
    assertThat(failure.get("next_turn_source").asText()).isEqualTo("SYSTEM");
    assertThat(calls(SYSTEM_SECRET)).isEmpty();
  }

  @Test
  void aKeyRotatedBetweenTwoStepsOfTheTurnFailsWithChangedAndNeverSwitchesToTheSystem() throws Exception {
    practice("turn-1");
    jdbc.update("update llm.student_assistant_key set secret_version = secret_version + 1 where student_id = ?",
        student);

    JsonNode failure = step(body("ASSISTED", "PRACTICE", "turn-1", "STUDENT_ONLY"), 424);

    assertThat(failure.get("code").asText()).isEqualTo("LLM_STUDENT_KEY");
    assertThat(failure.get("reason").asText()).isEqualTo("STUDENT_KEY_CHANGED");
    assertThat(calls(STUDENT_SECRET)).hasSize(1);
    assertThat(calls(SYSTEM_SECRET)).isEmpty();
    assertThat(turnScope("turn-1")).isEqualTo("STUDENT");
  }

  @Test
  void aSystemTurnKeepsItsRealCredentialDeploymentAndModelEvenIfTheChainChangesBetweenSteps() throws Exception {
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);

    JsonNode first = practice("turn-1");

    assertThat(first.get("credential_scope").asText()).isEqualTo("SYSTEM");
    Map<String, Object> row = jdbc.queryForMap("select credential_scope, credential_id, deployment_id, model_id,"
        + " secret_version, attempt_id from llm.assistant_turn_credential where student_id = ? and turn_id = ?",
        student, "turn-1");
    assertThat(row).containsEntry("credential_scope", "SYSTEM").containsEntry("credential_id", systemCredential)
        .containsEntry("deployment_id", systemDeployment).containsEntry("model_id", "sys-model")
        .containsEntry("attempt_id", attempt);
    assertThat(row.get("secret_version")).isNull();
    jdbc.update("update llm.course_function_model_config set model_deployment_id = ? where course_cohort_id = ?",
        pinnedDeployment, course);

    JsonNode retry = practice("turn-1");

    assertThat(retry.get("model").asText()).isEqualTo("sys-model");
    assertThat(calls(SYSTEM_SECRET)).hasSize(2).allSatisfy(sent ->
        assertThat(json.readTree(sent.getBodyAsString()).get("model").asText()).isEqualTo("sys-model"));
    assertThat(practice("turn-2").get("model").asText()).isEqualTo("pinned-model");
  }

  @Test
  void theSameTurnIdInAnotherAttemptDoesNotRecoverTheRowOfTheFirstOne() throws Exception {
    practice("turn-1");
    attempt = UUID.randomUUID();
    jdbc.update("update llm.student_assistant_key set status = 'FAILING', last_failure_reason = 'STUDENT_KEY_INVALID',"
        + " last_failure_at = now() where student_id = ?", student);

    JsonNode other = practice("turn-1");

    assertThat(other.get("credential_scope").asText()).isEqualTo("SYSTEM");
    assertThat(turnRows()).isEqualTo(2);
  }

  // Tests: the routing reason of every call (AC-14)

  private List<String> routingReasons() {
    return jdbc.queryForList("select routing_reason from llm.ai_call_log where user_id = ? order by occurred_at",
        String.class, student);
  }

  @Test
  void aStudentCallIsLoggedAsStudentWhetherItSucceedsOrFails() throws Exception {
    practice("turn-1");
    assertThat(routingReasons()).contains("STUDENT").doesNotContain("STUDENT_FALLBACK");

    providerFails(401);
    step(body("ASSISTED", "PRACTICE", "turn-1", "STUDENT_THEN_SYSTEM"), 424);

    assertThat(routingReasons().stream().filter("STUDENT"::equals).count()).isEqualTo(2);
  }

  @Test
  void aTurnThatLeavesForThePlatformBecauseTheKeyIsMissingIsLoggedAsAFallback() throws Exception {
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);

    practice("turn-1");

    assertThat(routingReasons()).contains("STUDENT_FALLBACK").doesNotContain("STUDENT");
  }

  @Test
  void aTurnThatLeavesForThePlatformBecauseTheKeyFailedIsLoggedAsAFallback() throws Exception {
    providerFails(401);
    step(body("ASSISTED", "PRACTICE", "turn-1", "STUDENT_THEN_SYSTEM"), 424);
    jdbc.update("delete from llm.ai_call_log where user_id = ?", student);

    practice("turn-2");

    assertThat(routingReasons()).contains("STUDENT_FALLBACK").doesNotContain("STUDENT");
  }

  @Test
  void callsOfTheAssistantWithoutAStudentKeyAreLoggedAsOrganization() throws Exception {
    policy("SYSTEM_ONLY");

    practice("turn-1");
    step(body("ASSISTED", "ASSESSMENT", "turn-2", "SYSTEM_ONLY"), 200);

    assertThat(routingReasons()).isNotEmpty().containsOnly("ORG");
  }

  // Tests: the daily quota with a student key

  private void usedSteps(int steps) {
    jdbc.update("delete from llm.assistant_usage_daily where learner_id = ?", student);
    jdbc.update("insert into llm.assistant_usage_daily(organization_id, learner_id, assistance, usage_day, steps)"
        + " values (?, ?, 'ASSISTED', ?, ?)", TestOrganization.ID, student, LocalDate.now(ZoneOffset.UTC), steps);
  }

  private int usedSteps() {
    return jdbc.queryForObject("select coalesce(sum(steps), 0) from llm.assistant_usage_daily where learner_id = ?",
        Integer.class, student);
  }

  @Test
  void aStudentKeyStepCountsAgainstTheDailyQuotaAndTheLastOneStillAnswers() throws Exception {
    usedSteps(assistedDailyCap - 1);

    JsonNode answer = practice("turn-1");

    assertThat(answer.get("credential_scope").asText()).isEqualTo("STUDENT");
    assertThat(usedSteps()).isEqualTo(assistedDailyCap);
  }

  @Test
  void anExhaustedDailyQuotaIs429EvenWithAStudentKeyAndNothingReachesTheProvider() throws Exception {
    usedSteps(assistedDailyCap);

    MockHttpServletResponse response = json(body("ASSISTED", "PRACTICE", "turn-1", "STUDENT_ONLY"));

    assertThat(response.getStatus()).isEqualTo(429);
    assertThat(PROVIDER.getAllServeEvents()).isEmpty();
    assertThat(usedSteps()).isEqualTo(assistedDailyCap);
  }

  @Test
  void twoConcurrentStepsWithOneStepLeftOnTheQuotaLetExactlyOnePass() throws Exception {
    usedSteps(assistedDailyCap - 1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch go = new CountDownLatch(1);
    try {
      List<Future<Integer>> results = List.of("turn-a", "turn-b").stream().map(turn -> pool.submit(() -> {
        String request = body("ASSISTED", "PRACTICE", turn, "STUDENT_THEN_SYSTEM");
        go.await();
        return json(request).getStatus();
      })).toList();
      go.countDown();
      List<Integer> statuses = new java.util.ArrayList<>();
      for (Future<Integer> result : results) {
        statuses.add(result.get(30, TimeUnit.SECONDS));
      }
      assertThat(statuses).containsExactlyInAnyOrder(200, 429);
      assertThat(usedSteps()).isEqualTo(assistedDailyCap);
    } finally {
      pool.shutdownNow();
    }
  }

  // Tests: the stream and the secrets

  @Test
  void theStreamReportsTheScopeOfTheKeyInItsUsageEvent() throws Exception {
    String events = stream(body("ASSISTED", "PRACTICE", "turn-1", "STUDENT_THEN_SYSTEM"));

    assertThat(events).contains("event:usage").contains("\"credential_scope\":\"STUDENT\"")
        .contains("\"model\":\"pinned-model\"");
  }

  @Test
  void theErrorEventOfAStreamCarriesTheReasonTheNextSourceAndTheStatus() throws Exception {
    providerFails(401);

    String events = stream(body("ASSISTED", "PRACTICE", "turn-1", "STUDENT_THEN_SYSTEM"));

    assertThat(events).contains("event:error").contains("\"status\":424").contains("\"code\":\"LLM_STUDENT_KEY\"")
        .contains("\"reason\":\"STUDENT_KEY_INVALID\"").contains("\"next_turn_source\":\"SYSTEM\"")
        .doesNotContain("fallback_next_turn").doesNotContain("Incorrect API key");
  }

  @Test
  void theKeyNeverAppearsInLogsEvenWhenTheProviderEchoesItInAFailure() throws Exception {
    providerFails(401);

    step(body("ASSISTED", "PRACTICE", "turn-1", "STUDENT_THEN_SYSTEM"), 424);
    stream(body("ASSISTED", "PRACTICE", "turn-2", "STUDENT_THEN_SYSTEM"));

    assertThat(logs.list).isNotEmpty();
    assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
        .noneMatch(line -> line.contains(STUDENT_SECRET) || line.contains(SYSTEM_SECRET));
    assertThat(logs.list).extracting(ILoggingEvent::getThrowableProxy).allSatisfy(proxy -> {
      if (proxy != null) {
        assertThat(ch.qos.logback.classic.spi.ThrowableProxyUtil.asString(proxy)).doesNotContain(STUDENT_SECRET);
      }
    });
  }
}
