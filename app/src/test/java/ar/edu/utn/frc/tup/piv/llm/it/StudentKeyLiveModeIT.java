package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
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

/** El caso de producción de punta a punta contra Postgres: un intento congelado en STUDENT_ONLY, sin
 * key del alumno, deja de recibir 424 cuando el profesor pasa el curso a STUDENT_THEN_SYSTEM y el
 * turno siguiente lo atiende el sistema. */
@org.springframework.context.annotation.Import(StudentKeyAssistantIT.FixedStudentEndpointServedByWireMock.class)
@org.springframework.test.context.TestPropertySource(properties = {"llm.student-keys.admitted-providers=",
    "llm.student-keys.allow-insecure-http=true"})
class StudentKeyLiveModeIT extends AbstractIntegrationIT {
  private static final String STEPS = "/api/llm/assistant/steps";
  private static final String SYSTEM_SECRET = "sk-system-RAWSECRET-0011223344556677";
  private static final String CHAT = "/v1/chat/completions";
  private static final String THEN = "STUDENT_THEN_SYSTEM";
  private static final String ONLY = "STUDENT_ONLY";
  private static final WireMockServer PROVIDER = new WireMockServer(
      WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());

  @Autowired GatewayBudget budget;
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID attempt = UUID.randomUUID();
  private final UUID systemCredential = UUID.randomUUID();
  private final UUID openaiDeploymentCredential = UUID.randomUUID();
  private final UUID systemDeployment = UUID.randomUUID();
  private final UUID openaiCode = UUID.randomUUID();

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
    budget.restore(List.of());
    PROVIDER.resetAll();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
        + " on conflict (course_id) do nothing", course, TestOrganization.ID);
    var system = crypto.encrypt("{\"apiKey\":\"" + SYSTEM_SECRET + "\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)"
        + " values (?,?,'openai-compatible',?,?::jsonb,?,?,'sk-s...6677',?,'ACTIVE')", TestOrganization.ID,
        systemCredential, "Sistema " + systemCredential, providerConfiguration(), system.value(), system.nonce(),
        TEACHER);
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)"
        + " values (?,?,'openai-compatible',?,?::jsonb,?,?,'sk-s...6677',?,'ACTIVE')", TestOrganization.ID,
        openaiDeploymentCredential, "OpenAI " + openaiDeploymentCredential, fixedStudentConfiguration(),
        system.value(), system.nonce(), TEACHER);
    deployment(systemDeployment, "sys-model");
    deployment(openaiCode, "openai-model", openaiDeploymentCredential);
    for (String function : List.of("tutor", "code_agent")) {
      jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
          + " values (?,?,?)", course, function, systemDeployment);
    }
    policy(ONLY);
    pin("openai", "code_agent", openaiCode, "openai-model");
    enable(openaiCode, false, true);
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    chat(SYSTEM_SECRET, "Pensá en recorrer la lista.");
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.assistant_turn_credential where student_id = ?", student);
    jdbc.update("delete from llm.assistant_usage_daily where learner_id = ?", student);
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    purgeCallLog("user_id = ?", student);
    jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", course);
    jdbc.update("delete from llm.function_availability_policy where organization_id = ?", TestOrganization.ID);
    jdbc.update("delete from llm.byok_enabled_model where deployment_id = ?", openaiCode);
    jdbc.update("delete from llm.model_deployments where id in (?, ?)", systemDeployment, openaiCode);
    jdbc.update("delete from llm.provider_credentials where id in (?, ?)", systemCredential,
        openaiDeploymentCredential);
    jdbc.update("delete from llm.course_organizations where course_id = ?", course);
  }

  // Fixtures

  private String fixedStudentConfiguration() throws Exception {
    return json.writeValueAsString(Map.of("baseUrl", ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog.OPENAI_BASE_URL));
  }

  private String providerConfiguration() throws Exception {
    return json.writeValueAsString(Map.of("baseUrl", PROVIDER.baseUrl() + "/v1"));
  }

  private void deployment(UUID id, String model) {
    deployment(id, model, systemCredential);
  }

  private void deployment(UUID id, String model, UUID credential) {
    jdbc.update("insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,"
        + "model_version,capabilities,evaluator_state) values (?,?,'openai-compatible','1',?,'1','{}'::jsonb,"
        + "'CANDIDATE')", id, credential, model);
  }

  private void policy(String mode) {
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
        + "assessment_mode,updated_by,updated_at) values (?,?,?,'SYSTEM_ONLY',?,now())",
        TestOrganization.ID, course, mode, TEACHER);
  }

  private void pin(String provider, String function, UUID deployment, String model) {
    jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,function,"
        + "model_id,deployment_id,position) values (?,?,?,?,?,?,0)", TestOrganization.ID, course, provider,
        function, model, deployment);
  }

  private void enable(UUID deployment, boolean tutor, boolean codeAgent) {
    // El ADMIN acepta el modelo para ASISTIDO y AGENTE, incluso con retención desconocida.
    jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,tutor_enabled,code_agent_enabled,"
        + "updated_by,updated_at,accepted_for_assisted_levels,accepted_by,accepted_at)"
        + " values (?,?,?,?,?,now(),true,?,now())", TestOrganization.ID, deployment, tutor, codeAgent,
        TEACHER, TEACHER);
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

  private String sse(String content) throws Exception {
    String delta = json.writeValueAsString(Map.of("choices",
        List.of(Map.of("index", 0, "delta", Map.of("content", content)))));
    String end = json.writeValueAsString(Map.of("choices",
        List.of(Map.of("index", 0, "delta", Map.of(), "finish_reason", "stop")),
        "usage", Map.of("prompt_tokens", 100, "completion_tokens", 20)));
    String separator = String.valueOf((char) 10).repeat(2);
    return "data: " + delta + separator + "data: " + end + separator + "data: [DONE]" + separator;
  }

  // The provider rejects the key of the student (a rejection wins over the good answer).
  private void chat(String secret, String content) throws Exception {
    String body = json.writeValueAsString(Map.of("choices",
        List.of(Map.of("message", Map.of("role", "assistant", "content", content), "finish_reason", "stop")),
        "usage", Map.of("prompt_tokens", 100, "completion_tokens", 20)));
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret))
        .willReturn(WireMock.aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody(body)));
  }

  // Requests

  private String body(String assistance, String turnId, String keyMode) throws Exception {
    Map<String, Object> context = new LinkedHashMap<>();
    context.put("attempt_id", attempt);
    context.put("student_id", student);
    context.put("course_id", course);
    context.put("attempt_mode", "PRACTICE");
    context.put("language", "java");
    context.put("turn_id", turnId);
    context.put("student_key_mode", keyMode);
    return json.writeValueAsString(Map.of("assistance", assistance,
        "messages", List.of(Map.of("role", "user", "content", "¿Cómo sumo una lista?")),
        "tools", List.of(), "attempt_context", context));
  }

  private MockHttpServletRequestBuilder call(String body) {
    return post(STEPS).header("X-Principal-Type", "service").header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.assistant.step").header("Idempotency-Key", UUID.randomUUID().toString())
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }

  private JsonNode step(String body, int status) throws Exception {
    MockHttpServletResponse response = mvc.perform(call(body)).andReturn().getResponse();
    String text = response.getContentAsString();
    assertThat(response.getStatus()).as(text).isEqualTo(status);
    assertThat(text).doesNotContain(SYSTEM_SECRET);
    return json.readTree(text);
  }

  private JsonNode ask(String turn, String mode, int status) throws Exception {
    return step(body("ASSISTED", turn, mode), status);
  }

  private List<String> routingReasons() {
    return jdbc.queryForList("select routing_reason from llm.ai_call_log where user_id = ? order by occurred_at",
        String.class, student);
  }

  @Test
  void aFrozenStudentOnlyAttemptIsServedBySystemOnceTheCourseAllowsTheFallback() throws Exception {
    JsonNode refused = step(body("ASSISTED", "turn-1", ONLY), 424);
    assertThat(refused.toString()).contains("STUDENT_KEY_REQUIRED");

    policy(THEN);
    JsonNode answered = step(body("ASSISTED", "turn-2", ONLY), 200);

    assertThat(answered.get("content").asText()).contains("recorrer la lista");
    assertThat(routingReasons()).last().isEqualTo("STUDENT_FALLBACK");
    assertThat(PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + SYSTEM_SECRET)))).hasSize(1);
  }

  @Test
  void aCourseThatStaysStudentOnlyKeepsRefusingTheTurn() throws Exception {
    step(body("ASSISTED", "turn-1", ONLY), 424);
    step(body("ASSISTED", "turn-2", ONLY), 424);
    assertThat(routingReasons()).doesNotContain("STUDENT_FALLBACK");
  }
}
