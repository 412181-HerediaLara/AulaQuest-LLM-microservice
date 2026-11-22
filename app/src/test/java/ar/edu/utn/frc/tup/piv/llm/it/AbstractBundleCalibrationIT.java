package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationRunWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Armado compartido de los IT de calibración por B3 con corrida real contra el proveedor local: un curso calibrado,
 * bundles de curso y de desafío, y la corrida despachada hasta aprobar.
 */
abstract class AbstractBundleCalibrationIT extends AbstractIntegrationIT {
  protected static final String COURSES = "/api/llm/courses/";
  protected static final String BUNDLES = "calibration-bundles";
  protected static final String COURSE_DIMENSIONS = "autonomia,claridad";
  protected static final String OWN_DIMENSIONS = "razonamiento,casos_borde";

  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;
  @Autowired ProviderCredentialRepository models;
  @Autowired EncryptedSecretService encrypted;
  @Autowired CalibrationRunWorker worker;
  @Autowired CalibrationRunRepository runs;

  protected HttpServer server;
  /** Claves de dimensión que el proveedor responde en la corrida que se despacha. */
  protected volatile List<String> providerKeys = List.of();
  /** Nota que el proveedor local responde en cada clave (80 salvo que el test pida otra). */
  protected volatile int providerScore = 80;

  @BeforeEach
  void prepare() throws Exception {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE', calibration_target=false"
        + " where evaluator_state='ACTIVE' or calibration_target");
    jdbc.update("delete from llm.gateway_budget_policies where function_key = 'EVALUATOR'");
    jdbc.update("insert into llm.gateway_budget_policies (organization_id, policy_id, function_key, period_kind,"
        + " max_calls, max_tokens, max_cost_usd, reason) values ('a0000000-0000-4000-8000-000000000001'::uuid, ?,"
        + " 'EVALUATOR', 'UTC_DAY', 100000, 100000000, 100000.0, 'Challenge own calibration IT')", UUID.randomUUID());
    while (true) {
      var claimed = runs.claimNextQueued();
      if (claimed.isEmpty()) {
        break;
      }
      runs.fail(claimed.orElseThrow().id(), "TEST_DRAINED", "Fila residual de otro IT");
    }
    startProvider();
  }

  @AfterEach
  void stop() {
    if (server != null) {
      server.stop(0);
    }
  }

  // ---------------------------------------------------------------- ayudas

  protected String path(UUID course, String tail) {
    return COURSES + course + "/" + tail;
  }

  protected long count(String sql, Object... args) {
    Long total = jdbc.queryForObject(sql, Long.class, args);
    return total == null ? 0 : total;
  }

  protected String stateOf(UUID run) {
    return jdbc.queryForObject("select state from llm.calibration_runs where id = ?", String.class, run);
  }

  protected UUID rubricOf(UUID run) {
    return jdbc.queryForObject("select rubric_version_id from llm.calibration_runs where id = ?", UUID.class, run);
  }

  protected UUID activeRunOf(UUID course) {
    return jdbc.queryForObject("select calibration_run_id from llm.active_calibrations where course_id = ?",
        UUID.class, course);
  }

  protected UUID assignedRun(UUID challenge) {
    return jdbc.queryForObject("select calibration_run_id from llm.challenge_calibration_assignments"
        + " where challenge_id = ?", UUID.class, challenge);
  }

  protected List<UUID> snapshotSkillsOf(UUID run) {
    return jdbc.queryForList("select skill_version_id from llm.calibration_skill_snapshots"
        + " where calibration_run_id = ? order by execution_order, snapshot_id", UUID.class, run);
  }

  protected JsonNode create(UUID course, ObjectNode bundle) throws Exception {
    return body(createRaw(course, UUID.randomUUID(), bundle).andExpect(status().isCreated()));
  }

  protected org.springframework.test.web.servlet.ResultActions createRaw(UUID course, UUID key, ObjectNode bundle)
      throws Exception {
    return mvc.perform(asHumanTeacher(post(path(course, BUNDLES)), course)
        .header("Idempotency-Key", key.toString()).header("X-Request-Id", "req-" + key)
        .content(bundle.toString()));
  }

  /** Lanza la corrida del borrador creado, la ejecuta con el proveedor local y devuelve su id. */
  protected UUID launchAndRun(UUID course, JsonNode created, String keys) throws Exception {
    providerKeys = List.of(keys.split(","));
    UUID draft = UUID.fromString(created.path("draft_id").asText());
    var run = body(mvc.perform(asHumanTeacher(post(path(course, "calibration-drafts/" + draft + "/runs")), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).header("X-Request-Id", "req-run"))
        .andExpect(result -> assertThat(result.getResponse().getStatus())
            .as(result.getResponse().getContentAsString()).isEqualTo(202)));
    worker.dispatch();
    return UUID.fromString(run.path("id").asText());
  }

  /** Calibra un curso por B3 hasta dejarle una calibración activa con una skill propia. */
  protected UUID calibrateCourse(UUID course) throws Exception {
    var created = create(course, courseBundle("Rúbrica del curso " + course));
    UUID run = launchAndRun(course, created, COURSE_DIMENSIONS);
    assertThat(stateOf(run)).isEqualTo("PASSED");
    assertThat(activeRunOf(course)).isEqualTo(run);
    return run;
  }

  protected ObjectNode levels() {
    ObjectNode levels = json.createObjectNode();
    levels.set("low", anchor("Sin intentos propios.", 25));
    levels.set("medium", anchor("Intenta con ayuda.", 60));
    levels.set("high", anchor("Resuelve solo y explica.", 90));
    return levels;
  }

  protected ObjectNode anchor(String behavior, int score) {
    return json.createObjectNode().put("behavior", behavior).put("example", behavior + " Ejemplo.")
        .put("reference_score", score);
  }

  protected ArrayNode dimensions(String... keys) {
    ArrayNode dimensions = json.createArrayNode();
    for (String key : keys) {
      dimensions.add(json.createObjectNode().put("key", key).put("name", key).put("weight", 50)
          .put("description", "Evalúa " + key).set("levels", levels()));
    }
    return dimensions;
  }

  protected ArrayNode ownDimensions() {
    return dimensions("razonamiento", "casos_borde");
  }

  protected ArrayNode cases(String... keys) {
    ArrayNode cases = json.createArrayNode();
    for (int i = 0; i < 3; i++) {
      ObjectNode scores = json.createObjectNode();
      for (String key : keys) {
        scores.put(key, 80);
      }
      ArrayNode transcript = json.createArrayNode()
          .add(json.createObjectNode().put("role", "STUDENT").put("content", "Pregunta " + i))
          .add(json.createObjectNode().put("role", "TUTOR").put("content", "Pensemos juntos " + i));
      cases.add(json.createObjectNode().put("level_hint", "MEDIUM").set("transcript", transcript));
      ((ObjectNode) cases.get(i)).set("reference_scores", scores);
    }
    return cases;
  }

  protected ObjectNode courseBundle(String name) {
    ObjectNode root = json.createObjectNode().put("schema_version", 2).put("kind", "COURSE");
    root.set("context", json.createObjectNode().put("rubric_name", name));
    root.set("skills", json.createArrayNode().add(json.createObjectNode().put("name", "Tono del curso")
        .put("markdown", "# Tono\n\nRespondé con preguntas guía.")));
    root.set("dimensions", dimensions("autonomia", "claridad"));
    root.set("golden_cases", cases("autonomia", "claridad"));
    return root;
  }

  /** Bundle de desafío; {@code dimensions} nulo hereda y {@code skills} nulo (ausente) hereda. */
  protected ObjectNode challengeBundle(UUID challenge, ArrayNode dimensions, ArrayNode skills) {
    ObjectNode root = json.createObjectNode().put("schema_version", 2).put("kind", "CHALLENGE")
        .put("challenge_id", challenge.toString());
    root.set("context", json.createObjectNode().put("rubric_name", "Rúbrica del desafío " + challenge));
    if (skills != null) {
      root.set("skills", skills);
    }
    if (dimensions != null) {
      root.set("dimensions", dimensions);
    }
    root.set("golden_cases", dimensions == null ? cases("autonomia", "claridad") : cases("razonamiento", "casos_borde"));
    return root;
  }

  /**
   * Nota que el proveedor local responde en una clave del pedido. Por defecto, {@link #providerScore}; los IT que
   * necesitan una nota por caso la sobreescriben.
   */
  protected int scoreFor(String request, String key) {
    return providerScore;
  }

  /** Proveedor OpenAI-compatible local: responde {@link #scoreFor} en cada clave de {@link #providerKeys}. */
  protected void startProvider() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/chat/completions", ex -> {
      String request = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      var match = Pattern.compile("profileHash.*?([a-f0-9]{64})").matcher(request);
      String hash = match.find() ? match.group(1) : "invalid-profile-hash";
      StringBuilder scores = new StringBuilder();
      for (String key : providerKeys) {
        if (scores.length() > 0) {
          scores.append(',');
        }
        scores.append("{\\\"unitId\\\":\\\"").append(key).append("\\\",\\\"score\\\":")
            .append(scoreFor(request, key)).append("}");
      }
      String content = "{\\\"schemaVersion\\\":\\\"1.0\\\",\\\"profileHash\\\":\\\"" + hash + "\\\",\\\"scores\\\":["
          + scores + "]}";
      byte[] payload = ("{\"choices\":[{\"message\":{\"content\":\"" + content
          + "\"}}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}").getBytes(StandardCharsets.UTF_8);
      ex.sendResponseHeaders(200, payload.length);
      ex.getResponseBody().write(payload);
      ex.close();
    });
    server.start();
    var credential = models.create(new ProviderCredentialRepository.NewCredential("openai-compatible",
        "local-" + UUID.randomUUID(), java.util.Map.of("baseUrl", "http://127.0.0.1:" + server.getAddress().getPort()
            + "/v1"), encrypted.encrypt("{\"apiKey\":\"sk-local-1234567\"}"), "sk-4567"), TEACHER);
    var deployment = models.createCandidate(credential.id(), descriptorDeModelo("modelo-local"), 3);
    models.markChatVerified(deployment.id());
    models.activate(deployment.id());
    // La corrida desde un borrador exige las capacidades certificadas del modelo.
    jdbc.update("update llm.model_deployments set capabilities = cast(? as jsonb) where id = ?",
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}", deployment.id());
  }

  protected static ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor descriptorDeModelo(String modelId) {
    return new ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor(modelId, modelId, null,
        new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities(true, true, true, true, true, true, false,
            false, false), java.util.Map.of());
  }
}
