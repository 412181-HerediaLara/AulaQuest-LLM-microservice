package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationHierarchyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationRunWorker;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** El veredicto por acuerdo de nivel (`llm.calibration.verdict.mode=levels`) de punta a punta con un proveedor local. */
@TestPropertySource(properties = "llm.calibration.verdict.mode=levels")
class CalibrationLevelsVerdictIT extends AbstractIntegrationIT {
  /** Sesgo constante de +6 sobre las notas del docente (85/90/88/92/85): mismo nivel, pero supera el MAE de 5. */
  static final String SHIFTED =
      "{\\\"AUTONOMY\\\":91,\\\"CLARITY\\\":96,\\\"PROGRESSION\\\":94,\\\"COMPLIANCE\\\":98,\\\"EFFICIENCY\\\":91}";

  @Autowired ProviderCredentialRepository models;
  @Autowired EncryptedSecretService crypto;
  @Autowired CalibrationRunWorker worker;
  @Autowired CalibrationRunRepository runs;
  @Autowired CalibrationHierarchyRepository hierarchy;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;
  HttpServer server;

  /** En tests Courses no está levantado: el permiso de calibración se resuelve como ALLOWED. */
  @BeforeEach
  void allowCalibrationPermissions() {
    lenient().when(calibrationPermissions.permissionOf(any()))
        .thenReturn(CalibrationPermission.ALLOWED);
  }

  /** El evaluador y el objetivo de calibración son únicos y una organización no pisa el de otra:
   * libera los que dejaron otros ITs para que activar acá no dé 409. */
  @BeforeEach
  void releaseEvaluatorLeftovers() {
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE', calibration_target=false"
        + " where evaluator_state='ACTIVE' or calibration_target");
  }

  /** El claim es global: drena corridas en cola de otros ITs para reclamar solo las propias. */
  @BeforeEach
  void drainCalibrationQueue() {
    seedEvaluatorBudgetPolicy();
    while (true) {
      var claimed = runs.claimNextQueued();
      if (claimed.isEmpty()) {
        return;
      }
      runs.fail(claimed.orElseThrow().id(), "TEST_DRAINED", "Fila residual de otro IT");
    }
  }

  private void seedEvaluatorBudgetPolicy() {
    jdbc.update("delete from llm.gateway_budget_policies where function_key = 'EVALUATOR'");
    jdbc.update(
        "insert into llm.gateway_budget_policies "
            + "(organization_id, policy_id, function_key, period_kind, max_calls, max_tokens, max_cost_usd, reason) "
            + "values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'EVALUATOR', 'UTC_DAY', 100000, 100000000, 100000.0, 'Calibration IT')",
        UUID.randomUUID());
  }

  /** Cada enqueue crea una sola corrida: basta un despacho del worker para procesarla. */
  private void dispatchCalibrationRun() {
    worker.dispatch();
  }

  @AfterEach
  void stop() {
    if (server != null) {
      server.stop(0);
    }
  }

  /** Convierte un mapa plano escapado (formato histórico PERFECT/BAD) a sus puntajes,
   * o {@code null} si el contenido no es ese formato (p. ej. una respuesta deliberadamente
   * malformada), en cuyo caso se devuelve tal cual al proveedor. */
  private static java.util.Map<String, Integer> flatScoresOf(String escapedJson) {
    try {
      var node = new com.fasterxml.jackson.databind.ObjectMapper()
          .readTree(escapedJson.replace("\\\"", "\""));
      if (!node.isObject() || node.isEmpty()) {
        return null;
      }
      java.util.Map<String, Integer> result = new java.util.LinkedHashMap<>();
      var fields = node.fields();
      while (fields.hasNext()) {
        var entry = fields.next();
        if (!entry.getValue().isInt()) {
          return null;
        }
        result.put(entry.getKey(), entry.getValue().asInt());
      }
      return result;
    } catch (Exception malformed) {
      return null;
    }
  }

  /** Proveedor OpenAI-compatible local; status/content definen qué responde el "modelo".
   * Para status 200 con un mapa plano de puntajes (PERFECT/BAD), el contenido se traduce
   * al contrato WP10-B (schemaVersion/profileHash/scores[]) con el profileHash real que
   * el servidor exigió en el prompt. */
  private void provider(int status, String content) throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/v1/chat/completions",
        ex -> {
          String request = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          String responseContent = content;
          if (status == 200) {
            var flat = flatScoresOf(content);
            if (flat != null) {
              Matcher match = Pattern.compile("profileHash.*?([a-f0-9]{64})").matcher(request);
              String hash = match.find() ? match.group(1) : "invalid-profile-hash";
              StringBuilder scores = new StringBuilder();
              for (var entry : flat.entrySet()) {
                if (scores.length() > 0) {
                  scores.append(',');
                }
                scores.append("{\\\"unitId\\\":\\\"")
                    .append(entry.getKey().toLowerCase(java.util.Locale.ROOT))
                    .append("\\\",\\\"score\\\":").append(entry.getValue()).append('}');
              }
              responseContent = "{\\\"schemaVersion\\\":\\\"1.0\\\",\\\"profileHash\\\":\\\""
                  + hash + "\\\",\\\"scores\\\":[" + scores + "]}";
            }
          }
          String payload =
              status == 200
                  ? "{\"choices\":[{\"message\":{\"content\":\""
                      + responseContent
                      + "\"}}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}"
                  : "{}";
          byte[] b = payload.getBytes(StandardCharsets.UTF_8);
          ex.sendResponseHeaders(status, b.length);
          ex.getResponseBody().write(b);
          ex.close();
        });
    server.start();
    var cred =
        models.create(
            new ProviderCredentialRepository.NewCredential("openai-compatible", "local-" + java.util.UUID.randomUUID(), java.util.Map.of(
                "baseUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1"), crypto.encrypt("{\"apiKey\":\"sk-local-1234567\"}"), "sk-4567"), TEACHER);
    var dep = models.createCandidate(cred.id(), descriptorDeModelo("modelo-local"), 3);
    models.markChatVerified(dep.id());
    models.activate(dep.id());
  }

  private record Setup(UUID course, String goldenSetId, String rubricId) { }

  private Setup publishedGoldenSetAndRubric() throws Exception {
    UUID c = UUID.randomUUID();
    ownCourse(c);
    String gbase = "/api/llm/courses/" + c + "/golden-sets";
    String gid =
        body(mvc.perform(asHumanTeacher(post(gbase), c).content("{\"name\":\"B\"}"))
                .andExpect(status().isCreated()))
            .path("id")
            .asText();
    for (int i = 0; i < 3; i++) {
      mvc.perform(asHumanTeacher(post(gbase + "/" + gid + "/cases"), c).content(GoldenSetFlowIT.CASE))
          .andExpect(status().isCreated());
    }
    mvc.perform(asHumanTeacher(post(gbase + "/" + gid + "/publish"), c)).andExpect(status().isOk());
    String rid =
        body(mvc.perform(
                    asHumanTeacher(post("/api/llm/courses/" + c + "/rubrics"), c)
                        .content(
                            "{\"template_version_id\":\"10000000-0000-0000-0000-000000000002\",\"name\":\"R\"}"))
                .andExpect(status().isCreated()))
            .path("id")
            .asText();
    mvc.perform(asHumanTeacher(post("/api/llm/courses/" + c + "/rubrics/" + rid + "/publish"), c))
        .andExpect(status().isOk());
    return new Setup(c, gid, rid);
  }

  private String enqueue(Setup s, UUID key) throws Exception {
    String body =
        "{\"rubric_version_id\":\""
            + s.rubricId()
            + "\",\"golden_set_version_id\":\""
            + s.goldenSetId()
            + "\"}";
    return body(mvc.perform(
                asHumanTeacher(post("/api/llm/courses/" + s.course() + "/calibrations"), s.course())
                    .header("Idempotency-Key", key.toString())
                    .content(body))
            .andExpect(status().isAccepted()))
        .path("id")
        .asText();
  }

  private com.fasterxml.jackson.databind.JsonNode run(Setup s, String runId) throws Exception {
    return body(
        mvc.perform(
                asHumanTeacher(
                    get("/api/llm/courses/" + s.course() + "/calibrations/" + runId), s.course()))
            .andExpect(status().isOk()));
  }

  @Test
  void aConstantBiasInsideTheTeachersLevelPassesInLevelsMode() throws Exception {
    provider(200, SHIFTED);
    var s = publishedGoldenSetAndRubric();
    String runId = enqueue(s, UUID.randomUUID());
    dispatchCalibrationRun();
    assertThat(run(s, runId).path("state").asText()).isEqualTo("PASSED");
    assertThat(failureDetailOf(runId)).isNull();
  }

  @Test
  void aModelThatScoresLowWhereTheTeacherScoredHighFailsAndExplainsTheLevels() throws Exception {
    provider(200, CalibrationFlowIT.BAD);
    var s = publishedGoldenSetAndRubric();
    String runId = enqueue(s, UUID.randomUUID());
    dispatchCalibrationRun();
    assertThat(run(s, runId).path("state").asText()).isEqualTo("FAILED");
    assertThat(failureDetailOf(runId))
        .contains("coincidió en el nivel del docente en el 0 % de las notas (mínimo 80 %)")
        .contains("se alejó 2 niveles (máximo 1)");
  }

  private String failureDetailOf(String runId) {
    return jdbc.queryForObject(
        "select failure_detail from llm.calibration_runs where id = ?::uuid", String.class, runId);
  }

  private static ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor descriptorDeModelo(String modelId) {
    return new ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor(
        modelId,
        modelId,
        null,
        new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities(
            true, true, true, true, true, true, false, false, false),
        java.util.Map.of());
  }
}
