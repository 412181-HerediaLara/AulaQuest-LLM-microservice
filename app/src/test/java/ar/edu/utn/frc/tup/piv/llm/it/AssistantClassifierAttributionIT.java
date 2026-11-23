package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** El asistente del IDE con la key propia del alumno (BYOK), de punta a punta contra Postgres y un
 * proveedor simulado con WireMock: qué credencial elige cada turno, que se fija para todo el turno,
 * qué pasa cuando la key falla y que la key no sale nunca en una respuesta ni en un log. */
@org.springframework.test.context.TestPropertySource(properties = "llm.tutor.intent-classifier.enabled=true")
@org.springframework.context.annotation.Import(StudentKeyAssistantIT.FixedStudentEndpointServedByWireMock.class)
class AssistantClassifierAttributionIT extends AbstractIntegrationIT {
  @org.springframework.beans.factory.annotation.Autowired
  private ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantRegistryPort registry;
  private static final String STEPS = "/api/llm/assistant/steps";
  private static final String STUDENT_SECRET = "sk-student-RAWSECRET-0123456789abcdef";
  private static final String SYSTEM_SECRET = "sk-system-RAWSECRET-fedcba9876543210";
  private static final String SOLUTION = "int total = values.stream().mapToInt(Integer::intValue).sum();";
  private static final String CHAT = "/v1/chat/completions";
  private static final WireMockServer PROVIDER = new WireMockServer(
      WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());

  private UUID catalogOpenAi;
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID systemCredential = UUID.randomUUID();
  private final UUID systemDeployment = UUID.randomUUID();
  private final UUID pinnedDeployment = UUID.randomUUID();
  private final UUID studentCredential = UUID.randomUUID();
  private ListAppender<ILoggingEvent> logs;

  @BeforeAll
  static void startProvider() {
    PROVIDER.start();
    StudentKeyAssistantIT.servedBy = PROVIDER.baseUrl();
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
    catalogOpenAi = ByokCatalogSeed.openAi(jdbc, TEACHER);
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    studentKey("ACTIVE", null);
    policy("STUDENT_THEN_SYSTEM");
    chat(SYSTEM_SECRET, 200, "Pensá en recorrer la lista y acumular.");
    chat(STUDENT_SECRET, 200, "Probá con un acumulador.");
  }

  @AfterEach
  void cleanUp() {
    ByokCatalogSeed.withdraw(jdbc, catalogOpenAi);
    ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).detachAppender(logs);
    jdbc.update("delete from llm.assistant_turn_credential where student_id = ?", student);
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);
    purgeCallLog("user_id = ?", student);
    jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", course);
    jdbc.update("delete from llm.byok_enabled_model where deployment_id = ?", pinnedDeployment);
    jdbc.update("delete from llm.model_deployments where id in (?, ?)", systemDeployment, pinnedDeployment);
    ByokCatalogSeed.dropEmptyProviders(jdbc);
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
    // El modelo que el curso fija para la key del alumno es del catálogo BYOK.
    ByokCatalogSeed.catalogModel(jdbc, pinnedDeployment, TEACHER, TestOrganization.ID, null, "openai-compatible",
        "{\"baseUrl\":\"https://api.openai.com/v1\"}", "pinned-model");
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

  private void studentKey(String status, String reason) throws Exception {
    var secret = crypto.encrypt("{\"apiKey\":\"" + STUDENT_SECRET + "\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state,scope,"
        + "owner_user_id) values (?,?,'openai-compatible','Asistente OpenAI',?::jsonb,?,?,'sk-s...cdef',?,'ACTIVE',"
        + "'STUDENT',?)", TestOrganization.ID, studentCredential, fixedStudentConfiguration(), secret.value(),
        secret.nonce(), student, student);
    jdbc.update("insert into llm.student_assistant_key(id,organization_id,student_id,provider,credential_id,"
        + "status,last_failure_reason,last_failure_at,consent_version,consent_accepted_at,created_at)"
        + " values (?,?,?,'openai',?,?,?,?,'byok-v1',now(),now())", UUID.randomUUID(), TestOrganization.ID, student,
        studentCredential, status, reason, reason == null ? null : java.sql.Timestamp.from(Instant.now()));
  }

  // Una key de alumno solo sale a la dirección fija del catálogo; el proveedor simulado la atiende (ver el IT de la key).
  private String fixedStudentConfiguration() throws Exception {
    return json.writeValueAsString(Map.of("baseUrl", ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog.OPENAI_BASE_URL));
  }

  private String providerConfiguration() throws Exception {
    return json.writeValueAsString(Map.of("baseUrl", PROVIDER.baseUrl() + "/v1"));
  }

  private void policy(String mode) {
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
        + "assessment_mode,updated_by,updated_at) values (?,?,?,'SYSTEM_ONLY',?,now())",
        TestOrganization.ID, course, mode, TEACHER);
    jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,model_id,"
        + "deployment_id,position) values (?,?,'openai','pinned-model',?,0)", TestOrganization.ID, course,
        pinnedDeployment);
    jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,tutor_enabled,code_agent_enabled,"
        + "updated_by,updated_at,accepted_for_assisted_levels,accepted_by,accepted_at)"
        + " values (?,?,false,true,?,now(),true,?,now())", TestOrganization.ID, pinnedDeployment, TEACHER,
        TEACHER);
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

  // Requests

  private String body(String assistance, String attemptMode, String turnId, String keyMode) throws Exception {
    Map<String, Object> context = new java.util.LinkedHashMap<>();
    context.put("attempt_id", UUID.randomUUID());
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

  // Provider side

  private List<LoggedRequest> calls(String secret) {
    return PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret)));
  }

  @Test
  void studentStepAttributesClassifierToPlatformAndPersistsItsUsage() throws Exception {
    JsonNode result = practice("classifier-turn");
    assertThat(result.path("credential_scope").asText()).isEqualTo("STUDENT");
    assertThat(calls(SYSTEM_SECRET)).hasSize(1);
    assertThat(calls(STUDENT_SECRET)).hasSize(1);
    assertThat(result.path("usage").path("classifier_prompt_tokens").asInt()).isEqualTo(100);
    assertThat(result.path("usage").path("classifier_completion_tokens").asInt()).isEqualTo(20);
    var rows = jdbc.queryForList("select domain, course_cohort_id, credential_scope, input_tokens, output_tokens"
        + " from llm.ai_call_log where user_id = ?", student);
    assertThat(rows).hasSize(2);
    assertThat(rows).allSatisfy(row -> {
      assertThat(row.get("domain")).isEqualTo("assistant");
      assertThat(row.get("course_cohort_id")).isEqualTo(course);
    });
    var studentRows = rows.stream().filter(row -> "STUDENT".equals(row.get("credential_scope"))).toList();
    assertThat(studentRows).hasSize(1);
    assertThat(((Number) studentRows.getFirst().get("input_tokens")).intValue()
        + ((Number) studentRows.getFirst().get("output_tokens")).intValue()).isEqualTo(120);
    assertThat(rows.stream().filter(row -> !"STUDENT".equals(row.get("credential_scope"))))
        .singleElement().satisfies(row -> assertThat(row.get("credential_scope")).isIn("GLOBAL", "COURSE"));
    assertThat(rows.stream().mapToInt(row -> ((Number) row.get("input_tokens")).intValue()
        + ((Number) row.get("output_tokens")).intValue()).sum()).isEqualTo(240);
    assertThat(jdbc.queryForObject("select count(*) from llm.gateway_economic_accounts where student_id = ?",
        Integer.class, student)).isZero();
  }

  @Test
  void recordsBothTokenPairsOnTheStep() {
    UUID step = UUID.randomUUID();
    var owner = new ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantRegistryPort.TurnOwner(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
        ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance.ASSISTED);
    registry.startStep(owner, true, new ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantRegistryPort.StepStart(step, UUID.randomUUID(),
        ar.edu.utn.frc.tup.piv.llm.domain.ai.CodeFragments.hash("request").substring(ar.edu.utn.frc.tup.piv.llm.domain.ai.CodeFragments.PREFIX.length()), 7));
    registry.stepEnded(step, new ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantRegistryPort.StepEnd("COMPLETED", "other", "stop",
        ar.edu.utn.frc.tup.piv.llm.domain.ai.CodeFragments.hash("answer"), 6, 0,
        new ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantRegistryPort.Usage(11, 7, null, 2L, "test", "model", 5, 3), null, List.of(), ar.edu.utn.frc.tup.piv.llm.domain.ai.GuardAction.NONE));
    var row = jdbc.queryForMap("select prompt_tokens, completion_tokens, classifier_prompt_tokens,"
        + " classifier_completion_tokens from llm.assistant_step where id = ?", step);
    assertThat(row.get("prompt_tokens")).isEqualTo(11);
    assertThat(row.get("completion_tokens")).isEqualTo(7);
    assertThat(row.get("classifier_prompt_tokens")).isEqualTo(5);
    assertThat(row.get("classifier_completion_tokens")).isEqualTo(3);
  }
}
