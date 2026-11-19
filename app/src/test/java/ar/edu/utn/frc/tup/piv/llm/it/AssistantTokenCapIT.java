package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CodeFragments;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** El tope de tokens por intento y nivel al admitir un paso, de punta a punta contra Postgres y un
 * proveedor simulado: la suma (modelo y clasificador), el corte al empezar un turno, la continuación
 * de un turno que cruzó el tope, el corte con cada alcance de key y el aislamiento entre intentos,
 * niveles y alumnos. */
@org.springframework.test.context.TestPropertySource(properties = "llm.tutor.intent-classifier.enabled=true")
class AssistantTokenCapIT extends AbstractIntegrationIT {
  private static final String STEPS = "/api/llm/assistant/steps";
  private static final String STUDENT_SECRET = "sk-student-CAPSECRET-0123456789abcdef";
  private static final String SYSTEM_SECRET = "sk-system-CAPSECRET-fedcba9876543210";
  private static final String CHAT = "/v1/chat/completions";
  private static final WireMockServer PROVIDER = new WireMockServer(
      WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());

  @Autowired
  private AssistantRegistryPort registry;
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID otherStudent = UUID.randomUUID();
  private final UUID systemCredential = UUID.randomUUID();
  private final UUID systemDeployment = UUID.randomUUID();
  private final UUID pinnedDeployment = UUID.randomUUID();
  private final UUID studentCredential = UUID.randomUUID();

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
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
        + " on conflict (course_id) do nothing", course, TestOrganization.ID);
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    systemChain();
    chat(SYSTEM_SECRET);
    chat(STUDENT_SECRET);
  }

  @AfterEach
  void cleanUp() {
    for (UUID learner : List.of(student, otherStudent)) {
      jdbc.update("delete from llm.assistant_usage_daily where learner_id = ?", learner);
      jdbc.update("delete from llm.assistant_step where turn_id in (select id from llm.assistant_turn"
          + " where learner_id = ?)", learner);
      jdbc.update("delete from llm.assistant_turn_credential where student_id = ?", learner);
      jdbc.update("delete from llm.assistant_turn where learner_id = ?", learner);
      purgeCallLog("user_id = ?", learner);
    }
    jdbc.update("delete from llm.course_student_key_model where course_cohort_id = ?", course);
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);
    jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", course);
    jdbc.update("delete from llm.model_deployments where id in (?, ?)", systemDeployment, pinnedDeployment);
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
    courseChain();
  }

  private void courseChain() {
    for (String function : List.of("tutor", "code_agent", "moderator")) {
      jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
          + " values (?,?,?)", course, function, systemDeployment);
    }
  }

  private void deployment(UUID id, String model) {
    jdbc.update("insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,"
        + "model_version,capabilities,evaluator_state) values (?,?,'openai-compatible','1',?,'1','{}'::jsonb,"
        + "'CANDIDATE')", id, systemCredential, model);
  }

  private void studentKey() throws Exception {
    var secret = crypto.encrypt("{\"apiKey\":\"" + STUDENT_SECRET + "\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state,scope,"
        + "owner_user_id) values (?,?,'openai-compatible','Asistente OpenAI',?::jsonb,?,?,'sk-s...cdef',?,'ACTIVE',"
        + "'STUDENT',?)", TestOrganization.ID, studentCredential, providerConfiguration(), secret.value(),
        secret.nonce(), student, student);
    jdbc.update("insert into llm.student_assistant_key(id,organization_id,student_id,provider,credential_id,"
        + "status,consent_version,consent_accepted_at,created_at)"
        + " values (?,?,?,'openai',?,'ACTIVE','byok-v1',now(),now())", UUID.randomUUID(), TestOrganization.ID,
        student, studentCredential);
    jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
        + "assessment_mode,updated_by,updated_at) values (?,?,'STUDENT_THEN_SYSTEM','SYSTEM_ONLY',?,now())",
        TestOrganization.ID, course, TEACHER);
    jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,model_id,"
        + "deployment_id,position) values (?,?,'openai','pinned-model',?,0)", TestOrganization.ID, course,
        pinnedDeployment);
  }

  private String providerConfiguration() throws Exception {
    return json.writeValueAsString(Map.of("baseUrl", PROVIDER.baseUrl() + "/v1"));
  }

  // Each provider call spends 100 + 20 tokens; the classifier answers text it cannot read (UNREADABLE),
  // so it spends its own 100 + 20 without cutting the step.
  private void chat(String secret) throws Exception {
    String body = json.writeValueAsString(Map.of("choices",
        List.of(Map.of("message", Map.of("role", "assistant", "content", "Pensá en recorrer la lista."),
            "finish_reason", "stop")), "usage", Map.of("prompt_tokens", 100, "completion_tokens", 20)));
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret))
        .willReturn(WireMock.aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody(body)));
  }

  // Usage written by earlier steps: model tokens and classifier tokens, in a step of any state.
  private void spent(UUID attempt, UUID learner, Assistance level, int model, int classifier) {
    UUID step = UUID.randomUUID();
    registry.startStep(new AssistantRegistryPort.TurnOwner(attempt, learner, course, level), true,
        new AssistantRegistryPort.StepStart(step, UUID.randomUUID(),
            CodeFragments.hash("request").substring(CodeFragments.PREFIX.length()), 7));
    registry.stepEnded(step, new AssistantRegistryPort.StepEnd("FAILED", "other", "error",
        CodeFragments.hash("answer"), 6, 0,
        new AssistantRegistryPort.Usage(model, 0, null, 2L, "test", "model", classifier, 0), null, List.of(),
        ar.edu.utn.frc.tup.piv.llm.domain.ai.GuardAction.NONE));
  }

  // Requests

  private String body(UUID attempt, UUID learner, Assistance level, Long cap, boolean continuation, String turn)
      throws Exception {
    Map<String, Object> context = new LinkedHashMap<>();
    context.put("attempt_id", attempt);
    context.put("student_id", learner);
    context.put("course_id", course);
    context.put("attempt_mode", turn == null ? "ASSESSMENT" : "PRACTICE");
    context.put("language", "java");
    if (turn != null) {
      context.put("turn_id", turn);
      context.put("student_key_mode", "STUDENT_THEN_SYSTEM");
    }
    if (cap != null) {
      context.put("token_cap", cap);
    }
    List<Map<String, Object>> messages = new ArrayList<>();
    messages.add(Map.of("role", "user", "content", "¿Cómo sumo una lista?"));
    if (continuation) {
      messages.add(Map.of("role", "assistant", "content", "", "tool_calls",
          List.of(Map.of("id", "c1", "name", "read_file", "arguments", "{}"))));
      messages.add(Map.of("role", "tool", "tool_call_id", "c1", "content", "class Main {}"));
    }
    return json.writeValueAsString(Map.of("assistance", level.name(), "messages", messages,
        "tools", List.of(Map.of("name", "read_file", "description", "read", "parameters", Map.of("type", "object"))),
        "attempt_context", context));
  }

  private MockHttpServletRequestBuilder call(String body, UUID key) {
    return post(STEPS).header("X-Principal-Type", "service").header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.assistant.step").header("Idempotency-Key", key.toString())
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }

  private MockHttpServletResponse send(String body) throws Exception {
    return mvc.perform(call(body, UUID.randomUUID())).andReturn().getResponse();
  }

  private JsonNode ok(String body) throws Exception {
    MockHttpServletResponse response = send(body);
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
    return json.readTree(response.getContentAsString());
  }

  private JsonNode capReached(MockHttpServletResponse response, long used, long cap, String level) throws Exception {
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(409);
    JsonNode problem = json.readTree(response.getContentAsString());
    assertThat(problem.path("code").asText()).isEqualTo("LLM_ASSISTANT_TOKEN_CAP_REACHED");
    assertThat(problem.path("reason").asText()).isEqualTo("CHALLENGE_TOKEN_CAP_REACHED");
    assertThat(problem.path("used_tokens").asLong()).isEqualTo(used);
    assertThat(problem.path("cap_tokens").asLong()).isEqualTo(cap);
    assertThat(problem.path("assistance").asText()).isEqualTo(level);
    return problem;
  }

  private int providerCalls() {
    return PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))).size();
  }

  private int dailySteps(UUID learner) {
    Integer steps = jdbc.queryForObject("select coalesce(sum(steps), 0) from llm.assistant_usage_daily"
        + " where learner_id = ?", Integer.class, learner);
    return steps == null ? 0 : steps;
  }

  @Test
  void aTurnThatBeginsAtTheCapIsCutWithTheSumOfTheModelAndTheClassifier() throws Exception {
    UUID attempt = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    JsonNode first = ok(body(attempt, student, Assistance.ASSISTED, 240L, false, null));
    assertThat(first.path("usage").path("prompt_tokens").asInt()).isEqualTo(100);
    assertThat(first.path("usage").path("classifier_prompt_tokens").asInt()).isEqualTo(100);
    int callsBefore = providerCalls();
    assertThat(dailySteps(student)).isEqualTo(1);

    String second = body(attempt, student, Assistance.ASSISTED, 240L, false, null);
    capReached(mvc.perform(call(second, key)).andReturn().getResponse(), 240, 240, "ASSISTED");

    assertThat(providerCalls()).isEqualTo(callsBefore);
    assertThat(dailySteps(student)).as("the refused step spends no daily quota").isEqualTo(1);
    // The same Idempotency-Key is free again: with more room the retry runs.
    MockHttpServletResponse retry = mvc.perform(call(body(attempt, student, Assistance.ASSISTED, 1000L, false, null),
        key)).andReturn().getResponse();
    assertThat(retry.getStatus()).as(retry.getContentAsString()).isEqualTo(200);
  }

  @Test
  void theCapAlsoCutsAStreamAsAnOrdinaryHttpAnswer() throws Exception {
    UUID attempt = UUID.randomUUID();
    spent(attempt, student, Assistance.ASSISTED, 300, 0);

    var response = mvc.perform(call(body(attempt, student, Assistance.ASSISTED, 300L, false, null), UUID.randomUUID())
        .accept(MediaType.TEXT_EVENT_STREAM)).andReturn();

    assertThat(response.getRequest().isAsyncStarted()).isFalse();
    capReached(response.getResponse(), 300, 300, "ASSISTED");
  }

  @Test
  void noCapOrRoomUnderTheCapChangesNothing() throws Exception {
    UUID attempt = UUID.randomUUID();
    spent(attempt, student, Assistance.ASSISTED, 239, 0);

    ok(body(attempt, student, Assistance.ASSISTED, 240L, false, null));
    // With no cap the same attempt goes on whatever it spent.
    ok(body(attempt, student, Assistance.ASSISTED, null, false, null));
    assertThat(send(body(attempt, student, Assistance.ASSISTED, 0L, false, null)).getStatus()).isEqualTo(422);
  }

  @Test
  void aTurnThatCrossedTheCapKeepsBeingServedAndTheNextOneIsNot() throws Exception {
    UUID attempt = UUID.randomUUID();
    ok(body(attempt, student, Assistance.AGENT, 100L, false, null));
    askedForTools(attempt);
    ok(body(attempt, student, Assistance.AGENT, 100L, true, null));
    askedForTools(attempt);
    ok(body(attempt, student, Assistance.AGENT, 100L, true, null));

    // 240 of the first step plus 120 of each continuation.
    MockHttpServletResponse next = send(body(attempt, student, Assistance.AGENT, 100L, false, null));
    capReached(next, 480, 100, "AGENT");
  }

  // The provider stub always stops; a continuation is only one when the turn's last step asked for tools.
  private void askedForTools(UUID attempt) {
    jdbc.update("update llm.assistant_step set finish_reason = 'tool_calls' where turn_id in"
        + " (select id from llm.assistant_turn where attempt_id = ?)", attempt);
  }

  @Test
  void aToolResultWithoutAnOpenTurnThatAskedForToolsDoesNotSkipTheCap() throws Exception {
    UUID attempt = UUID.randomUUID();
    spent(attempt, student, Assistance.AGENT, 300, 0);

    capReached(send(body(attempt, student, Assistance.AGENT, 100L, true, null)), 300, 100, "AGENT");
  }

  @Test
  void theCapOnlyReachedByTheClassifierStopsTheTurn() throws Exception {
    UUID attempt = UUID.randomUUID();
    spent(attempt, student, Assistance.ASSISTED, 0, 100);

    capReached(send(body(attempt, student, Assistance.ASSISTED, 100L, false, null)), 100, 100, "ASSISTED");
    ok(body(attempt, student, Assistance.ASSISTED, 101L, false, null));
  }

  @Test
  void theCapCutsWithTheStudentKeyAndRaisesNoBackup() throws Exception {
    studentKey();
    UUID attempt = UUID.randomUUID();
    spent(attempt, student, Assistance.ASSISTED, 500, 0);

    capReached(send(body(attempt, student, Assistance.ASSISTED, 500L, false, "turn-student")), 500, 500, "ASSISTED");

    assertThat(providerCalls()).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where user_id = ?", Integer.class, student))
        .isZero();
    assertThat(jdbc.queryForObject("select status from llm.student_assistant_key where student_id = ?",
        String.class, student)).isEqualTo("ACTIVE");
    assertThat(jdbc.queryForObject("select count(*) from llm.assistant_turn_credential where student_id = ?",
        Integer.class, student)).isZero();
  }

  @Test
  void theCapCutsWithTheCourseKeyAndRaisesNoBackup() throws Exception {
    UUID attempt = UUID.randomUUID();
    spent(attempt, student, Assistance.ASSISTED, 500, 0);

    capReached(send(body(attempt, student, Assistance.ASSISTED, 500L, false, null)), 500, 500, "ASSISTED");

    assertThat(providerCalls()).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where user_id = ?", Integer.class, student))
        .isZero();
  }

  @Test
  void theCapCutsWithTheGlobalKeyAndRaisesNoBackup() throws Exception {
    jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", course);
    UUID attempt = UUID.randomUUID();
    spent(attempt, student, Assistance.ASSISTED, 500, 0);

    capReached(send(body(attempt, student, Assistance.ASSISTED, 500L, false, null)), 500, 500, "ASSISTED");

    assertThat(providerCalls()).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where user_id = ?", Integer.class, student))
        .isZero();
  }

  @Test
  void anotherAttemptLevelOrStudentIsNotAffectedAlsoWithConcurrentSteps() throws Exception {
    UUID attemptA = UUID.randomUUID();
    UUID attemptB = UUID.randomUUID();
    spent(attemptA, student, Assistance.ASSISTED, 500, 0);
    spent(attemptB, otherStudent, Assistance.ASSISTED, 10, 0);

    var pool = Executors.newFixedThreadPool(4);
    try {
      List<Callable<Integer>> steps = List.of(
          () -> send(body(attemptA, student, Assistance.ASSISTED, 500L, false, null)).getStatus(),
          () -> send(body(attemptA, student, Assistance.AGENT, 500L, false, null)).getStatus(),
          () -> send(body(UUID.randomUUID(), student, Assistance.ASSISTED, 500L, false, null)).getStatus(),
          () -> send(body(attemptB, otherStudent, Assistance.ASSISTED, 500L, false, null)).getStatus());
      List<Integer> statuses = new ArrayList<>();
      for (Future<Integer> status : pool.invokeAll(steps)) {
        statuses.add(status.get());
      }
      assertThat(statuses).containsExactly(409, 200, 200, 200);
    } finally {
      pool.shutdownNow();
    }
  }
}
