package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.CalibrationProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.TeacherKeyCalibrationScope;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationRunWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Fase 4c: la calibración del curso pagada con la key personal del docente (decisión 11, C13). */
class TeacherKeyCalibrationIT extends AbstractIntegrationIT {
  private static final String SCORES = "{\\\"AUTONOMY\\\":85,\\\"CLARITY\\\":90,\\\"PROGRESSION\\\":88,"
      + "\\\"COMPLIANCE\\\":92,\\\"EFFICIENCY\\\":85}";
  private static final String TERMS = "v2";
  private static final String CHAT_CAPABILITIES = "{\"kind\":\"chat\",\"context_window_tokens\":131072,"
      + "\"tokenizer_id\":\"utf8-codepoint/4\",\"snapshot_version\":\"deployment-capabilities/1\","
      + "\"signature\":\"sha256:" + "0".repeat(64) + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}";

  @Autowired ProviderCredentialRepository models;
  @Autowired EncryptedSecretService crypto;
  @Autowired CalibrationRunWorker worker;
  @Autowired CalibrationRunRepository runs;
  @Autowired PersonalKeyRouting routing;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.calibration.TeacherKeyCalibration teacherKeys;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds par14;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;
  @MockitoSpyBean CalibrationProviderAdapter providerAdapter;
  HttpServer server;

  @BeforeEach
  void prepare() {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
    var limits = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
        .put("average", 3.5).put("dimension", 8);
    par14.update(null, limits, System.currentTimeMillis());
    par14.update(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID, limits, System.currentTimeMillis());
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE', calibration_target=false"
        + " where evaluator_state='ACTIVE' or calibration_target");
    jdbc.update("delete from llm.gateway_budget_policies where function_key = 'EVALUATOR'");
    jdbc.update("insert into llm.gateway_budget_policies (organization_id, policy_id, function_key, period_kind,"
        + " max_calls, max_tokens, max_cost_usd, reason) values ('a0000000-0000-4000-8000-000000000001'::uuid, ?,"
        + " 'EVALUATOR', 'UTC_DAY', 100000, 100000000, 100000.0, 'Teacher key IT')", UUID.randomUUID());
    while (true) {
      var claimed = runs.claimNextQueued();
      if (claimed.isEmpty()) {
        return;
      }
      runs.fail(claimed.orElseThrow().id(), "TEST_DRAINED", "Fila residual de otro IT");
    }
  }

  @AfterEach
  void stop() {
    if (server != null) {
      server.stop(0);
    }
  }

  @Test
  void theTeacherKeyPaysTheRunOnlyWhileItRunsAndPassingActivatesTheEvaluatorAndTheKey() throws Exception {
    var course = course();
    UUID model = personalModel(TEACHER);
    UUID credential = credentialOf(model);
    var setup = publishedGoldenSetAndRubric(course);
    List<Boolean> admittedDuringTheRun = Collections.synchronizedList(new ArrayList<>());
    doAnswer(call -> {
      admittedDuringTheRun.add(TeacherKeyCalibrationScope.admits(course, credential, TEACHER));
      return call.callRealMethod();
    }).when(providerAdapter).invoke(any(), any(), any());
    assertThat(routing.admits(attribution(course), ModelFunction.EVALUATOR, credential, TEACHER))
        .as("sin corrida ni activación la key personal no se admite").isFalse();

    String runId = enqueue(course, setup, model, TERMS).path("id").asText();

    assertThat(jdbc.queryForMap("select funding, personal_owner_user_id, personal_terms_version"
        + " from llm.calibration_runs where id = ?::uuid", runId))
        .containsEntry("funding", "TEACHER_KEY").containsEntry("personal_owner_user_id", TEACHER)
        .containsEntry("personal_terms_version", TERMS);
    assertThat(jdbc.queryForObject("select count(*) from llm.calibration_runs where course_id = ?"
        + " and funding = 'TEACHER_KEY'", Integer.class, course)).isEqualTo(3);
    for (int i = 0; i < 3; i++) {
      worker.dispatch();
    }

    assertThat(admittedDuringTheRun).isNotEmpty().containsOnly(true);
    assertThat(routing.admits(attribution(course), ModelFunction.EVALUATOR, credential, TEACHER))
        .as("terminada la corrida la key vuelve a no admitirse, y no hay activación todavía").isFalse();
    assertThat(jdbc.queryForObject("select state::text from llm.calibration_runs where id = ?::uuid",
        String.class, runId)).isEqualTo("PASSED");
    assertThat(evaluatorActivations(course)).isZero();

    activate(course, runId);

    assertThat(jdbc.queryForMap("select model_deployment_id, activation_state from"
        + " llm.course_function_model_config where course_cohort_id = ? and function = 'evaluator'", course))
        .containsEntry("model_deployment_id", model).containsEntry("activation_state", "ACTIVE");
    assertThat(evaluatorActivations(course)).isEqualTo(1);
    assertThat(jdbc.queryForObject("select terms_version from llm.personal_key_course_activation"
        + " where course_cohort_id = ? and enabled", String.class, course)).isEqualTo(TERMS);
  }

  @Test
  void theKeyIsAdmittedOnlyForItsOwnRun() {
    var course = course();
    UUID model = personalModel(TEACHER);
    UUID credential = credentialOf(model);
    var inRun = new TeacherKeyCalibrationScope.Run(course, credential, TEACHER);

    boolean admitted = TeacherKeyCalibrationScope.with(inRun,
        () -> routing.admits(attribution(course), ModelFunction.EVALUATOR, credential, TEACHER));
    boolean otherCourse = TeacherKeyCalibrationScope.with(inRun,
        () -> routing.admits(attribution(UUID.randomUUID()), ModelFunction.EVALUATOR, credential, TEACHER));
    boolean otherKey = TeacherKeyCalibrationScope.with(inRun,
        () -> routing.admits(attribution(course), ModelFunction.EVALUATOR, UUID.randomUUID(), TEACHER));
    boolean otherFunction = TeacherKeyCalibrationScope.with(inRun,
        () -> routing.admits(attribution(course), ModelFunction.TUTOR, credential, TEACHER));

    assertThat(admitted).isTrue();
    assertThat(otherCourse).isFalse();
    assertThat(otherKey).isFalse();
    assertThat(otherFunction).isFalse();
    assertThat(routing.admits(attribution(course), ModelFunction.EVALUATOR, credential, TEACHER)).isFalse();
  }

  @Test
  void aKeyOfAnotherTeacherIsForeignScopeAndLeavesNoRun() throws Exception {
    var course = course();
    UUID foreign = personalModel(UUID.randomUUID());
    var setup = publishedGoldenSetAndRubric(course);

    var problem = enqueueFails(course, setup, foreign, TERMS, 422);

    assertThat(problem.path("code").asText()).isEqualTo("LLM_DEPLOYMENT_FOREIGN_SCOPE");
    assertThat(jdbc.queryForObject("select count(*) from llm.calibration_runs where course_id = ?",
        Integer.class, course)).isZero();
  }

  @Test
  void aKeyOfAnotherOrganizationIsForeignScope() {
    var course = course();
    UUID model = personalModel(TEACHER);
    jdbc.update("update llm.course_organizations set organization_id = ? where course_id = ?",
        UUID.randomUUID(), course);

    var failure = org.assertj.core.api.Assertions.catchThrowableOfType(
        ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class,
        () -> teacherKeys.admit(course, model, TEACHER, TERMS));

    assertThat(failure).isNotNull();
    assertThat(failure.code()).isEqualTo("LLM_DEPLOYMENT_FOREIGN_SCOPE");
  }

  @Test
  void withoutTheCurrentTermsItIs422AndTheOrganizationRunKeepsItsFunding() throws Exception {
    var course = course();
    UUID model = personalModel(TEACHER);
    var setup = publishedGoldenSetAndRubric(course);

    var missing = enqueueFails(course, setup, model, null, 422);
    var old = enqueueFails(course, setup, model, "v1", 422);

    assertThat(missing.path("code").asText()).isEqualTo("LLM_PERSONAL_KEY_TERMS_REQUIRED");
    assertThat(old.path("code").asText()).isEqualTo("LLM_PERSONAL_KEY_TERMS_REQUIRED");
    assertThat(jdbc.queryForObject("select count(*) from llm.calibration_runs where course_id = ?",
        Integer.class, course)).isZero();
    String body = "{\"rubric_version_id\":\"" + setup.rubric() + "\",\"golden_set_version_id\":\""
        + setup.golden() + "\",\"deployment_id\":\"" + platformModel() + "\"}";
    var accepted = mvcJson(asHumanTeacher(post("/api/llm/courses/" + course + "/calibrations"), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(body), 202);
    assertThat(jdbc.queryForMap("select funding, personal_owner_user_id from llm.calibration_runs"
        + " where id = ?::uuid", accepted.path("id").asText()))
        .containsEntry("funding", "ORGANIZATION").containsEntry("personal_owner_user_id", null);
  }

  @Test
  void anUnknownFundingIs422() throws Exception {
    var course = course();
    var setup = publishedGoldenSetAndRubric(course);
    String body = "{\"rubric_version_id\":\"" + setup.rubric() + "\",\"golden_set_version_id\":\""
        + setup.golden() + "\",\"funding\":\"OTHER\"}";

    var problem = mvcJson(asHumanTeacher(post("/api/llm/courses/" + course + "/calibrations"), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(body), 422);

    assertThat(problem.path("errors").get(0).path("field").asText()).isEqualTo("funding");
  }

  @Test
  void theTeachersOwnKeyModelsAreOfferedAsPersonalKeyAndNobodyElsesAre() throws Exception {
    var course = course();
    UUID mine = personalModel(TEACHER);
    UUID foreign = personalModel(UUID.randomUUID());

    var page = mvcJson(asHumanTeacher(get("/api/llm/courses/{course}/calibration-models", course), course), 200);

    List<String> personal = new ArrayList<>();
    page.path("items").forEach(item -> {
      if ("PERSONAL_KEY".equals(item.path("source").asText())) {
        personal.add(item.path("id").asText());
      }
    });
    assertThat(personal).contains(mine.toString()).doesNotContain(foreign.toString());
  }

  private UUID course() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    return course;
  }

  private static AiCallAttribution attribution(UUID course) {
    return new AiCallAttribution(AiCallDomain.PLATFORM, course, null);
  }

  private UUID credentialOf(UUID model) {
    return jdbc.queryForObject("select credential_id from llm.model_deployments where id = ?", UUID.class, model);
  }

  private int evaluatorActivations(UUID course) {
    return jdbc.queryForObject("select count(*) from llm.personal_key_course_activation where course_cohort_id = ?"
        + " and lower(function) = 'evaluator' and enabled", Integer.class, course);
  }

  // Un modelo de chat de una key personal (scope USER) de ese docente, contra un proveedor local.
  private UUID personalModel(UUID owner) {
    try {
      if (server == null) {
        provider();
      }
      var credential = models.create(new ProviderCredentialRepository.NewCredential("openai-compatible",
          "personal-" + UUID.randomUUID(), java.util.Map.of("baseUrl", "http://127.0.0.1:"
              + server.getAddress().getPort() + "/v1"),
          crypto.encrypt("{\"apiKey\":\"sk-local-1234567\"}"), "sk-4567"), owner);
      jdbc.update("update llm.provider_credentials set scope = 'USER', owner_user_id = ? where id = ?",
          owner, credential.id());
      UUID model = UUID.randomUUID();
      jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
          + " model_version, capabilities, evaluator_state) values (?, ?, 'openai-compatible', '1', 'modelo-local',"
          + " 'provider-managed', cast(? as jsonb), 'CANDIDATE')", model, credential.id(), CHAT_CAPABILITIES);
      return model;
    } catch (java.io.IOException failure) {
      throw new IllegalStateException(failure);
    }
  }

  private UUID platformModel() {
    var credential = models.create(new ProviderCredentialRepository.NewCredential("openai-compatible",
        "org-" + UUID.randomUUID(), java.util.Map.of("baseUrl", "http://127.0.0.1:"
            + server.getAddress().getPort() + "/v1"),
        crypto.encrypt("{\"apiKey\":\"sk-local-1234567\"}"), "sk-4567"), TEACHER);
    var deployment = models.createCandidate(credential.id(), new ar.edu.utn.frc.tup.piv.llm.provider.spi
        .ModelDescriptor("modelo-org", "modelo-org", null, new ar.edu.utn.frc.tup.piv.llm.provider.spi
        .ProviderCapabilities(true, true, true, true, true, true, false, false, false), java.util.Map.of()), 3);
    models.markChatVerified(deployment.id());
    return deployment.id();
  }

  // Proveedor OpenAI-compatible local que responde puntajes perfectos con el profileHash que exigió el prompt.
  private void provider() throws java.io.IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/chat/completions", exchange -> {
      String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      var match = Pattern.compile("profileHash.*?([a-f0-9]{64})").matcher(request);
      String hash = match.find() ? match.group(1) : "invalid-profile-hash";
      StringBuilder scores = new StringBuilder();
      new com.fasterxml.jackson.databind.ObjectMapper().readTree(SCORES.replace("\\\"", "\"")).fields()
          .forEachRemaining(entry -> scores.append(scores.length() > 0 ? "," : "")
              .append("{\\\"unitId\\\":\\\"").append(entry.getKey().toLowerCase(java.util.Locale.ROOT))
              .append("\\\",\\\"score\\\":").append(entry.getValue().asInt()).append('}'));
      String content = "{\\\"schemaVersion\\\":\\\"1.0\\\",\\\"profileHash\\\":\\\"" + hash
          + "\\\",\\\"scores\\\":[" + scores + "]}";
      byte[] payload = ("{\"choices\":[{\"message\":{\"content\":\"" + content
          + "\"}}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}").getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(200, payload.length);
      exchange.getResponseBody().write(payload);
      exchange.close();
    });
    server.start();
  }

  private record Setup(String golden, String rubric) { }

  private Setup publishedGoldenSetAndRubric(UUID course) throws Exception {
    String base = "/api/llm/courses/" + course + "/golden-sets";
    String golden = mvcJson(asHumanTeacher(post(base), course).content("{\"name\":\"B\"}"), 201).path("id").asText();
    for (int i = 0; i < 3; i++) {
      mvcJson(asHumanTeacher(post(base + "/" + golden + "/cases"), course).content(GoldenSetFlowIT.CASE), 201);
    }
    mvcJson(asHumanTeacher(post(base + "/" + golden + "/publish"), course), 200);
    String rubric = mvcJson(asHumanTeacher(post("/api/llm/courses/" + course + "/rubrics"), course).content(
        "{\"template_version_id\":\"10000000-0000-0000-0000-000000000002\",\"name\":\"R\"}"), 201)
        .path("id").asText();
    mvcJson(asHumanTeacher(post("/api/llm/courses/" + course + "/rubrics/" + rubric + "/publish"), course), 204);
    return new Setup(golden, rubric);
  }

  private MockHttpServletRequestBuilder enqueueRequest(UUID course, Setup setup, UUID model, String terms) {
    String body = "{\"rubric_version_id\":\"" + setup.rubric() + "\",\"golden_set_version_id\":\""
        + setup.golden() + "\",\"funding\":\"TEACHER_KEY\",\"personal_deployment_id\":\"" + model + "\""
        + (terms == null ? "" : ",\"accept_terms_version\":\"" + terms + "\"") + "}";
    return asHumanTeacher(post("/api/llm/courses/" + course + "/calibrations"), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(body);
  }

  private JsonNode enqueue(UUID course, Setup setup, UUID model, String terms) throws Exception {
    return mvcJson(enqueueRequest(course, setup, model, terms), 202);
  }

  private JsonNode enqueueFails(UUID course, Setup setup, UUID model, String terms, int status) throws Exception {
    return mvcJson(enqueueRequest(course, setup, model, terms), status);
  }

  private void activate(UUID course, String runId) throws Exception {
    String base = "/api/llm/courses/" + course + "/calibrations/" + runId;
    var preview = mvcJson(asHumanTeacher(post(base + "/activate-preview"), course), 200);
    mvcJson(asHumanTeacher(post(base + "/activate"), course).content("{\"preview_token\":\""
        + preview.path("preview_token").asText() + "\",\"challenge_ids\":[]}"), 200);
  }

  private JsonNode mvcJson(MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(request).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String content = response.getContentAsString();
    return content.isBlank() ? json.createObjectNode() : json.readTree(content);
  }
}
