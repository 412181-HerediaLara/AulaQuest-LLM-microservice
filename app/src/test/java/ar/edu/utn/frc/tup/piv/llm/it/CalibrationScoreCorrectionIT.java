package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationRunWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Corrección de puntajes sin perder el trabajo, una prueba por fila de la tabla:
 * nota de referencia (0 llamadas), aceptar las del modelo (0), reintento de un caso
 * (solo ese caso, 3 llamadas) y re-veredicto (0). La original no cambia nunca. */
// parallel-cases=1: el proveedor de prueba guioniza las primeras llamadas (malformedFirst, dispersedFirst) y
// asume que son las del primer caso, o sea casos en serie.
@TestPropertySource(properties = {"llm.calibration.parallel-cases=1", "llm.calibration.verdict.max-mean-error=3.5", "llm.calibration.verdict.max-dimension-error=8",
    "llm.calibration.repetitions=3", "llm.calibration.parallel-repetitions=3",
    // Esta prueba cuenta las llamadas al proveedor del evaluador; la corrida "sin paquete" del efecto tiene las suyas.
    "llm.calibration.effect.enabled=false",
    // El proveedor guionizado espera tres llamadas por caso: sin escalón (modo fijo equivalente).
    "llm.calibration.staged.initial-calls=3", "llm.calibration.staged.max-calls=3"})
class CalibrationScoreCorrectionIT extends AbstractIntegrationIT {
  /** Notas que el proveedor de prueba devuelve; coinciden con las de referencia del caso. */
  private static final Map<String, Integer> SCORES = Map.of(
      "AUTONOMY", 85, "CLARITY", 90, "PROGRESSION", 88, "COMPLIANCE", 92, "EFFICIENCY", 85);

  @Autowired ProviderCredentialRepository models;
  @Autowired EncryptedSecretService crypto;
  @Autowired CalibrationRunWorker worker;
  @Autowired CalibrationRunRepository runs;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  private final ObjectMapper mapper = new ObjectMapper();
  /** Llamadas recibidas por el proveedor de prueba. */
  private final AtomicInteger calls = new AtomicInteger();
  /** Cuántas de las primeras llamadas responden un formato inválido. */
  private int malformedFirst;
  /** Cuántas de las primeras llamadas responden AUTONOMY 40, 60 y 80 en vez de la nota de referencia. */
  private int dispersedFirst;
  private HttpServer server;

  @BeforeEach
  void setUp() {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE', calibration_target=false"
        + " where evaluator_state='ACTIVE' or calibration_target");
    jdbc.update("delete from llm.gateway_budget_policies where function_key = 'EVALUATOR'");
    jdbc.update(
        "insert into llm.gateway_budget_policies "
            + "(organization_id, policy_id, function_key, period_kind, max_calls, max_tokens, max_cost_usd, reason) "
            + "values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'EVALUATOR', 'UTC_DAY', 100000, 100000000, 100000.0, 'Score correction IT')",
        UUID.randomUUID());
    while (true) {
      var claimed = runs.claimNextQueued();
      if (claimed.isEmpty()) {
        break;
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
  void referenceNoteChangeRecalculatesVerdictWithoutCallingTheModel() throws Exception {
    Base base = passedRun();
    int before = calls.get();

    JsonNode derived = body(mvc.perform(asHumanTeacher(
            patch(base.path() + "/cases/" + base.caseId() + "/reference-scores"), base.course())
            .content("{\"reference_scores\":{\"AUTONOMY\":80,\"CLARITY\":90,\"PROGRESSION\":88,"
                + "\"COMPLIANCE\":92,\"EFFICIENCY\":85}}"))
        .andExpect(status().isCreated()));

    String derivedId = derived.path("run_id").asText();
    assertThat(derived.path("parent_run_id").asText()).isEqualTo(base.runId());
    assertThat(derived.path("sin_referencia_humana_independiente").asBoolean()).isFalse();
    assertThat(derived.path("cases_to_reevaluate").asInt()).isZero();

    JsonNode derivedRead = body(mvc.perform(asHumanTeacher(
            get("/api/llm/courses/" + base.course() + "/calibrations/" + derived.path("run_id").asText()),
            base.course())).andExpect(status().isOk()));
    assertThat(derivedRead.path("parent_run_id").asText()).as("la derivada apunta a su original")
        .isEqualTo(base.runId());
    JsonNode originalRead = body(mvc.perform(asHumanTeacher(get(base.path()), base.course()))
        .andExpect(status().isOk()));
    assertThat(originalRead.has("parent_run_id")).as("la original no tiene padre").isFalse();
    assertThat(derived.path("golden_set_version_id").asText()).isNotEqualTo(base.goldenSetId());

    worker.dispatch();

    assertThat(state(derivedId)).isEqualTo("PASSED");
    assertThat(calls.get()).as("corregir una nota no llama al modelo").isEqualTo(before);
    assertThat(state(base.runId())).as("la original no cambia").isEqualTo("PASSED");
    assertThat(jdbc.queryForObject("select golden_set_version_id::text from llm.calibration_runs where id = ?",
        String.class, UUID.fromString(base.runId()))).isEqualTo(base.goldenSetId());
    assertThat(jdbc.queryForObject("select state::text from llm.golden_set_versions where id = ?", String.class,
        UUID.fromString(derived.path("golden_set_version_id").asText()))).isEqualTo("PUBLISHED");
    assertThat(jdbc.queryForObject("select reference_scores::text || ' | ' || score_sources::text from llm.golden_set_cases"
        + " where golden_set_version_id = ? and case_order = 0", String.class,
        UUID.fromString(derived.path("golden_set_version_id").asText()))).contains("\"AUTONOMY\": 80").contains("\"AUTONOMY\": \"TEACHER\"");
  }

  @Test
  void referenceChangeOverTwentyPointsNeedsExplicitConfirmation() throws Exception {
    Base base = passedRun();
    String change = "{\"reference_scores\":{\"AUTONOMY\":60,\"CLARITY\":90,\"PROGRESSION\":88,"
        + "\"COMPLIANCE\":92,\"EFFICIENCY\":85}}";

    var conflict = mvc.perform(asHumanTeacher(
            patch(base.path() + "/cases/" + base.caseId() + "/reference-scores"), base.course())
            .content(change))
        .andExpect(status().isConflict())
        .andReturn().getResponse().getContentAsString();
    JsonNode problem = mapper.readTree(conflict);
    assertThat(problem.path("error").asText()).isEqualTo("confirmation_required");
    assertThat(problem.path("differences")).hasSize(1);
    assertThat(problem.path("differences").get(0).path("dimension").asText()).isEqualTo("AUTONOMY");
    assertThat(problem.path("differences").get(0).path("difference").asInt()).isEqualTo(25);

    mvc.perform(asHumanTeacher(patch(base.path() + "/cases/" + base.caseId() + "/reference-scores"), base.course())
            .content(change.replace("}}", "},\"confirm\":true}")))
        .andExpect(status().isCreated());
  }

  @Test
  void acceptingModelScoresOfOneCaseAndOfAllMarksTheRunWithoutIndependentReference() throws Exception {
    Base base = passedRun();
    int before = calls.get();

    JsonNode one = body(mvc.perform(asHumanTeacher(
            post(base.path() + "/cases/" + base.caseId() + ":accept-model-scores"), base.course()))
        .andExpect(status().isCreated()));
    assertThat(one.path("sin_referencia_humana_independiente").asBoolean()).isTrue();
    worker.dispatch();
    assertThat(state(one.path("run_id").asText())).isEqualTo("PASSED");

    JsonNode all = body(mvc.perform(asHumanTeacher(post(base.path() + ":accept-model-scores"), base.course()))
        .andExpect(status().isCreated()));
    assertThat(all.path("sin_referencia_humana_independiente").asBoolean()).isTrue();
    worker.dispatch();
    assertThat(state(all.path("run_id").asText())).isEqualTo("PASSED");

    assertThat(calls.get()).as("aceptar las notas del modelo no llama al modelo").isEqualTo(before);
    assertThat(jdbc.queryForObject("select score_sources->>'CLARITY' from llm.golden_set_cases"
        + " where golden_set_version_id = ? and case_order = 0", String.class,
        UUID.fromString(all.path("golden_set_version_id").asText()))).isEqualTo("MODEL_ACCEPTED");
  }

  @Test
  void retryingOneFailedCaseCallsTheModelOnlyForThatCase() throws Exception {
    malformedFirst = 3;
    Base base = failedRun();
    assertThat(calls.get()).isEqualTo(9);

    JsonNode retry = body(mvc.perform(asHumanTeacher(
            post(base.path() + "/cases/" + base.caseId() + ":retry"), base.course()))
        .andExpect(status().isAccepted()));
    assertThat(retry.path("cases_to_reevaluate").asInt()).isEqualTo(1);
    worker.dispatch();

    assertThat(state(retry.path("run_id").asText())).isEqualTo("PASSED");
    assertThat(calls.get()).as("solo el caso reintentado: 3 repeticiones").isEqualTo(12);
  }

  @Test
  void aCaseWithScatteredRepetitionsIsMarkedUnstableAndTheOthersAreNot() throws Exception {
    dispersedFirst = 3;
    Base base = terminalRun();

    JsonNode metrics = mapper.readTree(mvc.perform(asHumanTeacher(get(base.path() + "/metrics"), base.course()))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

    Map<String, Boolean> unstableByCase = new java.util.HashMap<>();
    for (JsonNode item : metrics.path("metrics")) {
      assertThat(item.has("unstable")).as("cada dimensión informa unstable").isTrue();
      unstableByCase.merge(item.path("case_id").asText(), item.path("unstable").asBoolean(), Boolean::logicalOr);
    }
    assertThat(unstableByCase).hasSize(3);
    assertThat(unstableByCase.values().stream().filter(Boolean::booleanValue)).hasSize(1);
    assertThat(unstableByCase.get(base.caseId().toString())).as("el primer caso es el disperso").isTrue();
  }

  @Test
  void aCaseWithConsistentRepetitionsIsNotUnstable() throws Exception {
    Base base = passedRun();

    JsonNode metrics = mapper.readTree(mvc.perform(asHumanTeacher(get(base.path() + "/metrics"), base.course()))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

    assertThat(metrics.path("metrics")).isNotEmpty().allSatisfy(
        item -> assertThat(item.path("unstable").asBoolean(true)).isFalse());
  }

  @Test
  void retryingAStableCaseIsRefused() throws Exception {
    Base base = passedRun();

    mvc.perform(asHumanTeacher(post(base.path() + "/cases/" + base.caseId() + ":retry"), base.course()))
        .andExpect(status().isConflict());
  }

  @Test
  void reVerdictRecalculatesWithoutCallingTheModel() throws Exception {
    Base base = passedRun();
    int before = calls.get();

    JsonNode derived = body(mvc.perform(asHumanTeacher(post(base.path() + ":re-verdict"), base.course()))
        .andExpect(status().isCreated()));
    assertThat(derived.path("golden_set_version_id").asText()).isEqualTo(base.goldenSetId());
    worker.dispatch();

    assertThat(state(derived.path("run_id").asText())).isEqualTo("PASSED");
    assertThat(calls.get()).isEqualTo(before);
  }

  @Test
  void unknownCaseIsNotFound() throws Exception {
    Base base = passedRun();

    mvc.perform(asHumanTeacher(
            patch(base.path() + "/cases/" + UUID.randomUUID() + "/reference-scores"), base.course())
            .content("{\"reference_scores\":{\"AUTONOMY\":85}}"))
        .andExpect(status().isNotFound());
  }

  /** Corrida terminada en PASSED con el golden set publicado y el proveedor sano. */
  private Base passedRun() throws Exception {
    provider();
    Setup setup = publishedGoldenSetAndRubric();
    String runId = enqueue(setup);
    worker.dispatch();
    assertThat(state(runId)).isEqualTo("PASSED");
    return new Base(setup.course(), setup.goldenSetId(), runId, caseIdOf(setup.goldenSetId()));
  }

  /** Corrida terminada, aprobada o no: la mediana dispersa puede reprobar el veredicto. */
  private Base terminalRun() throws Exception {
    provider();
    Setup setup = publishedGoldenSetAndRubric();
    String runId = enqueue(setup);
    worker.dispatch();
    assertThat(state(runId)).isIn("PASSED", "FAILED");
    return new Base(setup.course(), setup.goldenSetId(), runId, caseIdOf(setup.goldenSetId()));
  }

  /** Corrida terminada en FAILED: el primer caso no tiene ninguna repetición válida. */
  private Base failedRun() throws Exception {
    provider();
    Setup setup = publishedGoldenSetAndRubric();
    String runId = enqueue(setup);
    worker.dispatch();
    assertThat(state(runId)).isEqualTo("FAILED");
    return new Base(setup.course(), setup.goldenSetId(), runId, caseIdOf(setup.goldenSetId()));
  }

  private UUID caseIdOf(String goldenSetId) {
    return jdbc.queryForObject("select id from llm.golden_set_cases where golden_set_version_id = ?"
        + " order by case_order limit 1", UUID.class, UUID.fromString(goldenSetId));
  }

  private String state(String runId) {
    return jdbc.queryForObject("select state::text from llm.calibration_runs where id = ?", String.class,
        UUID.fromString(runId));
  }

  private void provider() throws Exception {
    calls.set(0);
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/chat/completions", exchange -> {
      int call = calls.incrementAndGet();
      String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      String content = call <= malformedFirst ? "no es json" : scoresReply(request, call);
      String payload = mapper.writeValueAsString(Map.of(
          "choices", List.of(Map.of("message", Map.of("content", content))),
          "usage", Map.of("prompt_tokens", 10, "completion_tokens", 5)));
      byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(200, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    });
    server.start();
    var cred = models.create(new ProviderCredentialRepository.NewCredential("openai-compatible",
        "local-" + UUID.randomUUID(), Map.of("baseUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1"),
        crypto.encrypt("{\"apiKey\":\"sk-local-1234567\"}"), "sk-4567"), TEACHER);
    var dep = models.createCandidate(cred.id(), descriptorDeModelo("modelo-local"), 3);
    models.markChatVerified(dep.id());
    models.activate(dep.id());
  }

  private String scoresReply(String request, int call) {
    Matcher match = Pattern.compile("profileHash.*?([a-f0-9]{64})").matcher(request);
    String hash = match.find() ? match.group(1) : "invalid-profile-hash";
    List<Map<String, Object>> scores = SCORES.entrySet().stream()
        .map(entry -> Map.<String, Object>of("unitId", entry.getKey().toLowerCase(java.util.Locale.ROOT),
            "score", call <= dispersedFirst && "AUTONOMY".equals(entry.getKey())
                ? 40 + 20 * ((call - 1) % 3) : entry.getValue()))
        .toList();
    try {
      return mapper.writeValueAsString(Map.of("schemaVersion", "1.0", "profileHash", hash, "scores", scores));
    } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
      throw new IllegalStateException(failure);
    }
  }

  private Setup publishedGoldenSetAndRubric() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    String gbase = "/api/llm/courses/" + course + "/golden-sets";
    String gid = body(mvc.perform(asHumanTeacher(post(gbase), course).content("{\"name\":\"B\"}"))
        .andExpect(status().isCreated())).path("id").asText();
    for (int i = 0; i < 3; i++) {
      mvc.perform(asHumanTeacher(post(gbase + "/" + gid + "/cases"), course).content(GoldenSetFlowIT.CASE))
          .andExpect(status().isCreated());
    }
    mvc.perform(asHumanTeacher(post(gbase + "/" + gid + "/publish"), course)).andExpect(status().isOk());
    String rid = body(mvc.perform(asHumanTeacher(post("/api/llm/courses/" + course + "/rubrics"), course)
            .content("{\"template_version_id\":\"10000000-0000-0000-0000-000000000002\",\"name\":\"R\"}"))
        .andExpect(status().isCreated())).path("id").asText();
    mvc.perform(asHumanTeacher(post("/api/llm/courses/" + course + "/rubrics/" + rid + "/publish"), course))
        .andExpect(status().isOk());
    return new Setup(course, gid, rid);
  }

  private String enqueue(Setup setup) throws Exception {
    String request = "{\"rubric_version_id\":\"" + setup.rubricId() + "\",\"golden_set_version_id\":\""
        + setup.goldenSetId() + "\"}";
    return body(mvc.perform(asHumanTeacher(post("/api/llm/courses/" + setup.course() + "/calibrations"),
            setup.course()).header("Idempotency-Key", UUID.randomUUID().toString()).content(request))
        .andExpect(status().isAccepted())).path("id").asText();
  }

  private static ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor descriptorDeModelo(String modelId) {
    return new ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor(modelId, modelId, null,
        new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities(
            true, true, true, true, true, true, false, false, false),
        Map.of());
  }

  private record Setup(UUID course, String goldenSetId, String rubricId) { }

  private record Base(UUID course, String goldenSetId, String runId, UUID caseId) {
    String path() {
      return "/api/llm/courses/" + course + "/calibrations/" + runId;
    }
  }
}
