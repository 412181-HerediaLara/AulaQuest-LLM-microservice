package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.support.FunctionModeSeed;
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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** La compuerta de la función y el corte por clasificador al admitir un paso del asistente, de punta a
 * punta contra Postgres y un proveedor simulado: ninguna llamada sale con la función apagada (tampoco con
 * la key del alumno ni en un turno ya fijado), cada rechazo tiene su código 409 y no marca la key del
 * alumno como fallida, y el nivel socrático no responde sin su clasificador. */
@org.springframework.test.context.TestPropertySource(properties = {
    "llm.tutor.intent-classifier.enabled=true", "llm.tutor.intent-classifier.timeout-ms=700"})
class AssistantFunctionGateIT extends AbstractIntegrationIT {
  private static final String STEPS = "/api/llm/assistant/steps";
  private static final String STUDENT_SECRET = "sk-student-GATESECRET-0123456789abcdef";
  private static final String SYSTEM_SECRET = "sk-system-GATESECRET-fedcba9876543210";
  private static final String CHAT = "/v1/chat/completions";
  private static final WireMockServer PROVIDER = new WireMockServer(
      WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());

  @Autowired
  private GatewayBudget budget;
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID systemCredential = UUID.randomUUID();
  private final UUID systemDeployment = UUID.randomUUID();
  private final UUID moderatorDeployment = UUID.randomUUID();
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
    // GatewayBudgetRestorer carga el gasto real del día desde ai_call_log al arrancar el contexto, y esa
    // tabla la comparten todas las IT del fork: sin esto el presupuesto de TUTOR llega agotado (503
    // llm-provider) según qué clases corrieron antes. Se ponen los contadores en cero.
    budget.restore(List.of());
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
        + " on conflict (course_id) do nothing", course, TestOrganization.ID);
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    systemChain();
    chat(SYSTEM_SECRET);
    chat(STUDENT_SECRET);
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.function_availability_policy");
    jdbc.update("delete from llm.assistant_usage_daily where learner_id = ?", student);
    jdbc.update("delete from llm.assistant_step where turn_id in (select id from llm.assistant_turn"
        + " where learner_id = ?)", student);
    jdbc.update("delete from llm.assistant_turn_credential where student_id = ?", student);
    jdbc.update("delete from llm.assistant_turn where learner_id = ?", student);
    purgeCallLog("user_id = ?", student);
    jdbc.update("delete from llm.course_student_key_model where course_cohort_id = ?", course);
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);
    jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", course);
    jdbc.update("delete from llm.model_deployments where id in (?, ?, ?)", systemDeployment, moderatorDeployment,
        pinnedDeployment);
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
    deployment(moderatorDeployment, "mod-model");
    deployment(pinnedDeployment, "pinned-model");
    for (String function : List.of("tutor", "code_agent")) {
      jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
          + " values (?,?,?)", course, function, systemDeployment);
    }
    jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
        + " values (?,'moderator',?)", course, moderatorDeployment);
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

  // The model answers 100 + 20 tokens. The classifier (model mod-model) answers text it cannot read, which
  // is UNREADABLE and does not cut a step.
  private void chat(String secret) throws Exception {
    String body = json.writeValueAsString(Map.of("choices",
        List.of(Map.of("message", Map.of("role", "assistant", "content", "Pensá en recorrer la lista."),
            "finish_reason", "stop")), "usage", Map.of("prompt_tokens", 100, "completion_tokens", 20)));
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT)).atPriority(5)
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret))
        .willReturn(WireMock.aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody(body)));
  }

  // The classifier cannot run: the provider fails, or it answers later than the classifier may wait.
  private void classifierDown() {
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT)).atPriority(1)
        .withRequestBody(WireMock.matching(".*mod-model.*"))
        .willReturn(WireMock.aResponse().withStatus(500).withHeader("Content-Type", "application/json")
            .withBody("{\"error\":{\"message\":\"down\"}}")));
  }

  private void classifierSlow() {
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT)).atPriority(1)
        .withRequestBody(WireMock.matching(".*mod-model.*"))
        .willReturn(WireMock.aResponse().withStatus(200).withFixedDelay(2500)
            .withHeader("Content-Type", "application/json").withBody("{\"choices\":[]}")));
  }

  private void mode(ModelFunction function, FunctionMode mode) {
    FunctionModeSeed.set(jdbc, TestOrganization.ID, function, mode);
  }

  // Requests

  private String body(Assistance level, boolean continuation, String turn) throws Exception {
    return body(level, continuation, turn, UUID.nameUUIDFromBytes(("attempt-" + turn).getBytes()));
  }

  private String body(Assistance level, boolean continuation, String turn, UUID attempt) throws Exception {
    Map<String, Object> context = new LinkedHashMap<>();
    context.put("attempt_id", attempt);
    context.put("student_id", student);
    context.put("course_id", course);
    context.put("attempt_mode", turn == null ? "ASSESSMENT" : "PRACTICE");
    context.put("language", "java");
    if (turn != null) {
      context.put("turn_id", turn);
      context.put("student_key_mode", "STUDENT_THEN_SYSTEM");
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

  private MockHttpServletRequestBuilder call(String body) {
    return post(STEPS).header("X-Principal-Type", "service").header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.assistant.step").header("Idempotency-Key", UUID.randomUUID().toString())
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }

  private MockHttpServletResponse send(String body) throws Exception {
    return mvc.perform(call(body)).andReturn().getResponse();
  }

  private JsonNode problem(MockHttpServletResponse response, String code) throws Exception {
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(409);
    JsonNode problem = json.readTree(response.getContentAsString());
    assertThat(problem.path("code").asText()).isEqualTo(code);
    assertThat(response.getContentAsString()).doesNotContain(STUDENT_SECRET).doesNotContain(SYSTEM_SECRET);
    return problem;
  }

  private void ok(String body) throws Exception {
    MockHttpServletResponse response = send(body);
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
  }

  private int modelCalls() {
    return PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))
        .withRequestBody(WireMock.notMatching(".*mod-model.*"))).size();
  }

  private int providerCalls() {
    return PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))).size();
  }

  private void studentKeyUntouched() {
    var row = jdbc.queryForMap("select status, last_failure_reason from llm.student_assistant_key"
        + " where student_id = ?", student);
    assertThat(row.get("status")).isEqualTo("ACTIVE");
    assertThat(row.get("last_failure_reason")).isNull();
  }

  private int dailySteps() {
    Integer steps = jdbc.queryForObject("select coalesce(sum(steps), 0) from llm.assistant_usage_daily"
        + " where learner_id = ?", Integer.class, student);
    return steps == null ? 0 : steps;
  }

  // Function gate

  @Test
  void aFunctionInOffSendsNothingEvenWithTheStudentKey() throws Exception {
    studentKey();
    mode(ModelFunction.TUTOR, FunctionMode.OFF);
    mode(ModelFunction.CODE_AGENT, FunctionMode.OFF);

    problem(send(body(Assistance.SOCRATIC_TUTOR, false, "t-off")), "LLM_FUNCTION_DISABLED");
    problem(send(body(Assistance.ASSISTED, false, "t-off-2")), "LLM_FUNCTION_DISABLED");
    problem(send(body(Assistance.AGENT, false, null)), "LLM_FUNCTION_DISABLED");

    assertThat(providerCalls()).isZero();
    assertThat(dailySteps()).isZero();
    studentKeyUntouched();
  }

  @Test
  void aTurnAlreadyFixedOnTheStudentKeyIsStoppedWhenTheFunctionGoesOff() throws Exception {
    studentKey();
    ok(body(Assistance.AGENT, false, "t-fixed"));
    int before = providerCalls();
    mode(ModelFunction.CODE_AGENT, FunctionMode.OFF);

    problem(send(body(Assistance.AGENT, true, "t-fixed")), "LLM_FUNCTION_DISABLED");

    assertThat(providerCalls()).isEqualTo(before);
    studentKeyUntouched();
  }

  @Test
  void teacherKeyOnlyDoesNotEnableTheAssistantAndHasItsOwnCode() throws Exception {
    studentKey();
    mode(ModelFunction.TUTOR, FunctionMode.TEACHER_KEY_ONLY);

    JsonNode body = problem(send(body(Assistance.SOCRATIC_TUTOR, false, "t-teacher")),
        "LLM_FUNCTION_TEACHER_KEY_ONLY");

    assertThat(body.path("function").asText()).isEqualTo("tutor");
    assertThat(providerCalls()).isZero();
    studentKeyUntouched();
  }

  @Test
  void aModeratorInOffBlocksTheTutorAndTheCodeAgent() throws Exception {
    studentKey();
    mode(ModelFunction.MODERATOR, FunctionMode.OFF);

    problem(send(body(Assistance.SOCRATIC_TUTOR, false, "t-mod")), "LLM_FUNCTION_MODERATOR_UNAVAILABLE");
    problem(send(body(Assistance.AGENT, false, null)), "LLM_FUNCTION_MODERATOR_UNAVAILABLE");

    assertThat(providerCalls()).isZero();
    studentKeyUntouched();
  }

  @Test
  void withoutAModeRowEverythingAnswersAsToday() throws Exception {
    jdbc.update("delete from llm.function_availability_policy");
    ok(body(Assistance.ASSISTED, false, null));
    ok(body(Assistance.SOCRATIC_TUTOR, false, null));
  }

  @Test
  void theGateIsAnOrdinaryHttpAnswerAlsoForTheStream() throws Exception {
    mode(ModelFunction.TUTOR, FunctionMode.OFF);

    var result = mvc.perform(call(body(Assistance.SOCRATIC_TUTOR, false, null))
        .accept(MediaType.TEXT_EVENT_STREAM)).andReturn();

    assertThat(result.getRequest().isAsyncStarted()).isFalse();
    problem(result.getResponse(), "LLM_FUNCTION_DISABLED");
  }

  // Classifier at the socratic level

  @Test
  void theSocraticLevelIsCutWhenTheClassifierIsUnavailableAndTheModelIsNeverCalled() throws Exception {
    studentKey();
    classifierDown();

    JsonNode body = problem(send(body(Assistance.SOCRATIC_TUTOR, false, "t-down")),
        "LLM_ASSISTANT_CLASSIFIER_UNAVAILABLE");

    assertThat(body.path("assistance").asText()).isEqualTo("SOCRATIC_TUTOR");
    assertThat(modelCalls()).isZero();
    assertThat(dailySteps()).as("the cut step gives the quota back").isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.assistant_step where status = 'FAILED'"
        + " and prompt_tokens is null and classifier_prompt_tokens = 0", Integer.class))
        .as("the cut step is kept with the tokens of the classifier").isEqualTo(1);
    studentKeyUntouched();
  }

  @Test
  void theSocraticLevelIsCutWhenTheClassifierTimesOut() throws Exception {
    classifierSlow();

    problem(send(body(Assistance.SOCRATIC_TUTOR, false, null)), "LLM_ASSISTANT_CLASSIFIER_UNAVAILABLE");

    assertThat(modelCalls()).isZero();
  }

  @Test
  void theClassifierCutIsAnOrdinaryHttpAnswerAlsoForTheStream() throws Exception {
    classifierDown();

    var result = mvc.perform(call(body(Assistance.SOCRATIC_TUTOR, false, null))
        .accept(MediaType.TEXT_EVENT_STREAM)).andReturn();

    assertThat(result.getRequest().isAsyncStarted()).isFalse();
    problem(result.getResponse(), "LLM_ASSISTANT_CLASSIFIER_UNAVAILABLE");
    assertThat(modelCalls()).isZero();
  }

  @Test
  void anUnreadableClassifierAnswerDoesNotCutTheSocraticStep() throws Exception {
    ok(body(Assistance.SOCRATIC_TUTOR, false, null));
    assertThat(modelCalls()).isEqualTo(1);
  }

  @Test
  void assistedAndAgentGoOnWithoutClassifierWhenItIsDown() throws Exception {
    classifierDown();
    ok(body(Assistance.ASSISTED, false, null));
    ok(body(Assistance.AGENT, false, null));
    assertThat(modelCalls()).isEqualTo(2);
  }
}
