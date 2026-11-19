package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.support.FunctionModeSeed;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.sql.Timestamp;
import java.time.Instant;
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
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Con el agente de código en `TEACHER_KEY_ONLY`, de punta a punta contra Postgres y un proveedor
 * simulado: el turno sale con la key del alumno si el curso la admite, después con la del docente y,
 * solo con respaldo, con la de la organización; `STUDENT_ONLY` sin key del alumno sigue en 424 y los
 * niveles del asistente informan que la key del alumno aplica. */
@org.springframework.test.context.TestPropertySource(properties = {
    "llm.tutor.intent-classifier.enabled=true", "llm.tutor.intent-classifier.timeout-ms=700",
    "llm.student-keys.allow-insecure-http=true"})
class CodeAgentTeacherKeyOnlySourcesIT extends AbstractIntegrationIT {
  private static final String STEPS = "/api/llm/assistant/steps";
  private static final String STUDENT_SECRET = "sk-student-TKOSOURCES-0123456789abcdef";
  private static final String SYSTEM_SECRET = "sk-system-TKOSOURCES-fedcba9876543210";
  private static final String TEACHER_SECRET = "sk-teacher-TKOSOURCES-0011223344556677";
  private static final String CHAT = "/v1/chat/completions";
  private static final WireMockServer PROVIDER = new WireMockServer(
      WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());

  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID systemCredential = UUID.randomUUID();
  private final UUID systemDeployment = UUID.randomUUID();
  private final UUID moderatorDeployment = UUID.randomUUID();
  private final UUID pinCredential = UUID.randomUUID();
  private final UUID pinnedDeployment = UUID.randomUUID();
  private final UUID studentCredential = UUID.randomUUID();
  private final UUID teacherCredential = UUID.randomUUID();
  private final UUID teacherDeployment = UUID.randomUUID();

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
    chat(TEACHER_SECRET);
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
    jdbc.update("delete from llm.byok_enabled_model where deployment_id = ?", pinnedDeployment);
    jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", course);
    jdbc.update("delete from llm.personal_key_course_activation where course_cohort_id = ?", course);
    jdbc.update("delete from llm.model_deployments where id in (?, ?, ?, ?)", systemDeployment,
        moderatorDeployment, pinnedDeployment, teacherDeployment);
    jdbc.update("delete from llm.credential_economic_availability where credential_id in (?, ?, ?, ?)",
        systemCredential, pinCredential, studentCredential, teacherCredential);
    jdbc.update("delete from llm.provider_credentials where id in (?, ?, ?, ?)", systemCredential,
        pinCredential, studentCredential, teacherCredential);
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
    // El despliegue que el curso fija para la key del alumno declara el destino fijo de OpenAI: es lo
    // que el ADMIN habilitó para BYOK y lo que la retención del curso mira.
    var pin = crypto.encrypt("{\"apiKey\":\"" + SYSTEM_SECRET + "\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)"
        + " values (?,?,'openai-compatible',?,?::jsonb,?,?,'sk-s...3210',?,'ACTIVE')",
        TestOrganization.ID, pinCredential, "Pin " + pinCredential,
        json.writeValueAsString(Map.of("baseUrl", StudentKeyCatalog.OPENAI_BASE_URL)), pin.value(),
        pin.nonce(), TEACHER);
    deployment(systemDeployment, systemCredential, "sys-model");
    deployment(moderatorDeployment, systemCredential, "mod-model");
    deployment(pinnedDeployment, pinCredential, "pinned-model");
    for (String function : List.of("tutor", "code_agent")) {
      jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
          + " values (?,?,?)", course, function, systemDeployment);
    }
    jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
        + " values (?,'moderator',?)", course, moderatorDeployment);
  }

  private void deployment(UUID id, UUID credential, String model) {
    jdbc.update("insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,"
        + "model_version,capabilities,evaluator_state) values (?,?,'openai-compatible','1',?,'1','{}'::jsonb,"
        + "'CANDIDATE')", id, credential, model);
  }

  private void coursePolicy(String mode) {
    jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
        + "assessment_mode,updated_by,updated_at) values (?,?,?,'SYSTEM_ONLY',?,now())",
        TestOrganization.ID, course, mode, TEACHER);
    jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,model_id,"
        + "deployment_id,position) values (?,?,'openai','pinned-model',?,0)", TestOrganization.ID, course,
        pinnedDeployment);
    // El curso ofrece ese modelo para la key del alumno y el ADMIN lo aceptó para Asistido y Agente.
    jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,tutor_enabled,"
        + "code_agent_enabled,updated_by,updated_at,accepted_for_assisted_levels,accepted_by,accepted_at)"
        + " values (?,?,false,true,?,now(),true,?,now())", TestOrganization.ID, pinnedDeployment, TEACHER,
        TEACHER);
  }

  private void studentCredential(String status, String lastFailureReason) throws Exception {
    var secret = crypto.encrypt("{\"apiKey\":\"" + STUDENT_SECRET + "\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state,scope,"
        + "owner_user_id) values (?,?,'openai-compatible','Asistente OpenAI',?::jsonb,?,?,'sk-s...cdef',?,'ACTIVE',"
        + "'STUDENT',?)", TestOrganization.ID, studentCredential, providerConfiguration(), secret.value(),
        secret.nonce(), student, student);
    jdbc.update("insert into llm.student_assistant_key(id,organization_id,student_id,provider,credential_id,"
        + "status,last_failure_reason,last_failure_at,consent_version,consent_accepted_at,created_at)"
        + " values (?,?,?,'openai',?,?,?,?,'byok-v1',now(),now())", UUID.randomUUID(), TestOrganization.ID,
        student, studentCredential, status, lastFailureReason,
        lastFailureReason == null ? null : Timestamp.from(Instant.now()));
  }

  private void teacherKey() throws Exception {
    var secret = crypto.encrypt("{\"apiKey\":\"" + TEACHER_SECRET + "\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state,scope,"
        + "owner_user_id) values (?,?,'openai-compatible',?,?::jsonb,?,?,'sk-t...6677',?,'ACTIVE','USER',?)",
        TestOrganization.ID, teacherCredential, "Agente de código " + teacherCredential, providerConfiguration(),
        secret.value(), secret.nonce(), TEACHER, TEACHER);
    deployment(teacherDeployment, teacherCredential, "teacher-model");
    jdbc.update("insert into llm.personal_key_course_activation(owner_user_id,course_cohort_id,function,"
        + "model_deployment_id) values (?,?,'code_agent',?)", TEACHER, course, teacherDeployment);
  }

  private String providerConfiguration() throws Exception {
    return json.writeValueAsString(Map.of("baseUrl", PROVIDER.baseUrl() + "/v1"));
  }

  private void chat(String secret) throws Exception {
    String body = json.writeValueAsString(Map.of("choices",
        List.of(Map.of("message", Map.of("role", "assistant", "content", "Pensá en recorrer la lista."),
            "finish_reason", "stop")), "usage", Map.of("prompt_tokens", 100, "completion_tokens", 20)));
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT)).atPriority(5)
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret))
        .willReturn(WireMock.aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody(body)));
  }

  private void policy(FunctionMode mode, boolean fallback) {
    FunctionModeSeed.set(jdbc, TestOrganization.ID, ModelFunction.CODE_AGENT, mode);
    jdbc.update("update llm.function_availability_policy set fallback_to_org = ? where organization_id = ?"
        + " and function = 'code_agent'", fallback, TestOrganization.ID);
  }

  // Requests

  private String body(Assistance level, String turn, String studentKeyMode) throws Exception {
    Map<String, Object> context = new LinkedHashMap<>();
    context.put("attempt_id", UUID.nameUUIDFromBytes(("attempt-" + turn).getBytes()));
    context.put("student_id", student);
    context.put("course_id", course);
    context.put("attempt_mode", "PRACTICE");
    context.put("language", "java");
    context.put("turn_id", turn);
    context.put("student_key_mode", studentKeyMode);
    List<Map<String, Object>> messages = new ArrayList<>();
    messages.add(Map.of("role", "user", "content", "¿Cómo sumo una lista?"));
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

  private JsonNode problem(MockHttpServletResponse response, int status, String code) throws Exception {
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    JsonNode problem = json.readTree(response.getContentAsString());
    assertThat(problem.path("code").asText()).isEqualTo(code);
    assertThat(response.getContentAsString()).doesNotContain(STUDENT_SECRET).doesNotContain(SYSTEM_SECRET)
        .doesNotContain(TEACHER_SECRET);
    return problem;
  }

  private JsonNode ok(String body) throws Exception {
    MockHttpServletResponse response = send(body);
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
    String content = response.getContentAsString();
    assertThat(content).doesNotContain(STUDENT_SECRET).doesNotContain(SYSTEM_SECRET).doesNotContain(TEACHER_SECRET);
    return json.readTree(content);
  }

  // Llamadas del paso por key: el clasificador (mod-model) sale con la key del sistema y no cuenta.
  private int calls(String secret) {
    return PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret))
        .withRequestBody(WireMock.notMatching(".*mod-model.*"))).size();
  }

  private MockHttpServletResponse levels() throws Exception {
    var request = get("/api/llm/assistant/student-key-mode?course_id=" + course)
        .header("X-Principal-Type", "service").header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.assistant.step")
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
    return mvc.perform(request).andReturn().getResponse();
  }

  private JsonNode level(JsonNode report, String assistance) {
    for (JsonNode item : report.get("levels")) {
      if (assistance.equals(item.path("assistance").asText())) {
        return item;
      }
    }
    throw new AssertionError("Falta el nivel " + assistance + " en " + report);
  }

  // Con la función sin fila de modo responde como siempre, con la key del alumno.
  @Test
  void organizationStillAnswersWithTheStudentKey() throws Exception {
    coursePolicy("STUDENT_THEN_SYSTEM");
    studentCredential("ACTIVE", null);

    ok(body(Assistance.ASSISTED, "t-org", "STUDENT_THEN_SYSTEM"));

    assertThat(calls(STUDENT_SECRET)).isEqualTo(1);
    assertThat(calls(TEACHER_SECRET)).isZero();
    assertThat(calls(SYSTEM_SECRET)).isZero();
  }

  // Caso 5: TEACHER_KEY_ONLY sin respaldo, con key del alumno que sirve.
  @Test
  void teacherKeyOnlyAnswersWithTheStudentKeyFirst() throws Exception {
    policy(FunctionMode.TEACHER_KEY_ONLY, false);
    coursePolicy("STUDENT_THEN_SYSTEM");
    studentCredential("ACTIVE", null);
    teacherKey();

    ok(body(Assistance.ASSISTED, "t-student-first", "STUDENT_THEN_SYSTEM"));

    assertThat(calls(STUDENT_SECRET)).isEqualTo(1);
    assertThat(calls(TEACHER_SECRET)).isZero();
    assertThat(calls(SYSTEM_SECRET)).isZero();
  }

  // Con key del alumno pero sin moderador, el corte es de admisión: no gasta cuota ni llama a nadie.
  @Test
  void aStudentKeyDoesNotSkipTheModeratorUnderTeacherKeyOnly() throws Exception {
    policy(FunctionMode.TEACHER_KEY_ONLY, false);
    FunctionModeSeed.set(jdbc, TestOrganization.ID, ModelFunction.MODERATOR, FunctionMode.OFF);
    coursePolicy("STUDENT_THEN_SYSTEM");
    studentCredential("ACTIVE", null);

    problem(send(body(Assistance.ASSISTED, "t-student-no-moderator", "STUDENT_THEN_SYSTEM")), 409,
        "LLM_FUNCTION_MODERATOR_UNAVAILABLE");

    assertThat(calls(STUDENT_SECRET)).isZero();
    assertThat(jdbc.queryForObject("select coalesce(sum(steps),0) from llm.assistant_usage_daily"
        + " where learner_id = ?", Long.class, student)).isZero();
    assertThat(PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))
        .withRequestBody(WireMock.containing("mod-model")))).isEmpty();
  }

  // Caso 6: sin key del alumno, la del docente activada para el agente de código.
  @Test
  void teacherKeyOnlyAnswersWithTheTeacherKeyWhenTheStudentHasNone() throws Exception {
    policy(FunctionMode.TEACHER_KEY_ONLY, false);
    coursePolicy("STUDENT_THEN_SYSTEM");
    teacherKey();

    ok(body(Assistance.ASSISTED, "t-teacher", "STUDENT_THEN_SYSTEM"));

    assertThat(calls(TEACHER_SECRET)).isEqualTo(1);
    assertThat(calls(STUDENT_SECRET)).isZero();
    assertThat(calls(SYSTEM_SECRET)).isZero();
  }

  // Caso 6b: el nivel Agente sale con la misma key del docente.
  @Test
  void theAgentLevelAlsoAnswersWithTheTeacherKey() throws Exception {
    policy(FunctionMode.TEACHER_KEY_ONLY, false);
    coursePolicy("STUDENT_THEN_SYSTEM");
    teacherKey();

    ok(body(Assistance.AGENT, "t-teacher-agent", "STUDENT_THEN_SYSTEM"));

    assertThat(calls(TEACHER_SECRET)).isEqualTo(1);
    assertThat(calls(STUDENT_SECRET)).isZero();
    assertThat(calls(SYSTEM_SECRET)).isZero();
  }

  // Caso 7: la key del alumno que falló se saltea y el turno sigue con la del docente.
  @Test
  void aFailingStudentKeyGivesWayToTheTeacherKey() throws Exception {
    policy(FunctionMode.TEACHER_KEY_ONLY, false);
    coursePolicy("STUDENT_THEN_SYSTEM");
    studentCredential("FAILING", "AUTH");
    teacherKey();

    ok(body(Assistance.ASSISTED, "t-failing", "STUDENT_THEN_SYSTEM"));

    assertThat(calls(TEACHER_SECRET)).isEqualTo(1);
    assertThat(calls(STUDENT_SECRET)).isZero();
  }

  // Caso 9: con respaldo, una key del docente rechazada cae a la organización.
  @Test
  void aRejectedTeacherKeyFallsBackToTheOrganization() throws Exception {
    policy(FunctionMode.TEACHER_KEY_ONLY, true);
    coursePolicy("STUDENT_THEN_SYSTEM");
    teacherKey();
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT)).atPriority(1)
        .withHeader("Authorization", WireMock.equalTo("Bearer " + TEACHER_SECRET))
        .willReturn(WireMock.aResponse().withStatus(403).withHeader("Content-Type", "application/json")
            .withBody("{\"error\":{\"message\":\"denied\"}}")));

    ok(body(Assistance.ASSISTED, "t-rejected", "STUDENT_THEN_SYSTEM"));

    assertThat(calls(TEACHER_SECRET)).isEqualTo(1);
    assertThat(calls(SYSTEM_SECRET)).isEqualTo(1);
  }

  // Caso 10: sin keys pero con respaldo, responde la organización.
  @Test
  void withoutKeysTheFallbackAnswersWithTheOrganization() throws Exception {
    policy(FunctionMode.TEACHER_KEY_ONLY, true);
    coursePolicy("STUDENT_THEN_SYSTEM");

    ok(body(Assistance.ASSISTED, "t-fallback", "STUDENT_THEN_SYSTEM"));

    assertThat(calls(SYSTEM_SECRET)).isEqualTo(1);
    assertThat(calls(TEACHER_SECRET)).isZero();
    assertThat(calls(STUDENT_SECRET)).isZero();
  }

  // Caso 11: sin keys ni respaldo, el paso se corta antes de llamar a nadie.
  @Test
  void withoutKeysOrFallbackTheStepIsTeacherKeyOnly() throws Exception {
    policy(FunctionMode.TEACHER_KEY_ONLY, false);
    coursePolicy("STUDENT_THEN_SYSTEM");

    JsonNode problem = problem(send(body(Assistance.ASSISTED, "t-no-keys", "STUDENT_THEN_SYSTEM")), 409,
        "LLM_FUNCTION_TEACHER_KEY_ONLY");

    assertThat(problem.path("function").asText()).isEqualTo("code_agent");
    assertThat(calls(STUDENT_SECRET)).isZero();
    assertThat(calls(TEACHER_SECRET)).isZero();
    assertThat(calls(SYSTEM_SECRET)).isZero();
    // El corte es de admisión: no gastó cuota del día ni llamó al moderador.
    assertThat(jdbc.queryForObject("select coalesce(sum(steps),0) from llm.assistant_usage_daily"
        + " where learner_id = ?", Long.class, student)).isZero();
    assertThat(PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))
        .withRequestBody(WireMock.containing("mod-model")))).isEmpty();
  }

  // Caso 12: STUDENT_ONLY sin key del alumno que sirva no pasa al docente.
  @Test
  void studentOnlyNeverFallsToTheTeacherKey() throws Exception {
    policy(FunctionMode.TEACHER_KEY_ONLY, false);
    coursePolicy("STUDENT_ONLY");
    teacherKey();

    problem(send(body(Assistance.ASSISTED, "t-student-only", "STUDENT_ONLY")), 424, "LLM_STUDENT_KEY");

    assertThat(calls(TEACHER_SECRET)).isZero();
    assertThat(calls(SYSTEM_SECRET)).isZero();
  }

  // Caso L: los niveles de Asistido y Agente informan que la key del alumno aplica.
  @Test
  void theLevelsReportTheStudentKeyUnderTeacherKeyOnly() throws Exception {
    policy(FunctionMode.TEACHER_KEY_ONLY, false);
    coursePolicy("STUDENT_THEN_SYSTEM");

    MockHttpServletResponse response = levels();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
    JsonNode report = json.readTree(response.getContentAsString());

    for (String assistance : List.of("ASSISTED", "AGENT")) {
      JsonNode item = level(report, assistance);
      assertThat(item.path("byok_applicable").asBoolean()).as(assistance).isTrue();
      assertThat(item.path("reason").isNull()).as(assistance).isTrue();
    }
    assertThat(level(report, "SOCRATIC_TUTOR").path("byok_applicable").asBoolean()).isFalse();
  }
}
