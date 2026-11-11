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

class CalibrationFlowIT extends AbstractIntegrationIT {
  /** PAR-14 de plataforma publicado como lo hace Backoffice (evento): sin valor la corrida falla. */
  @BeforeEach
  void seedPlatformPar14() {
    var limits = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
        .put("average", 3.5).put("dimension", 8);
    par14.update(null, limits, System.currentTimeMillis());
    par14.update(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID, limits, System.currentTimeMillis());
  }

  @org.springframework.beans.factory.annotation.Autowired
  private ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds par14;

  static final String PERFECT =
      "{\\\"AUTONOMY\\\":85,\\\"CLARITY\\\":90,\\\"PROGRESSION\\\":88,\\\"COMPLIANCE\\\":92,\\\"EFFICIENCY\\\":85}";
  static final String BAD =
      "{\\\"AUTONOMY\\\":5,\\\"CLARITY\\\":5,\\\"PROGRESSION\\\":5,\\\"COMPLIANCE\\\":5,\\\"EFFICIENCY\\\":5}";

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

  /**
   * Cada enqueue crea un grupo de estabilidad de tres corridas (PAR-14): hay que procesarlas todas.
   */
  private void dispatchStabilityGroup() {
    for (int i = 0; i < 3; i++) {
      worker.dispatch();
    }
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

  private void modularProvider() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/v1/chat/completions",
        ex -> {
          String request = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          Matcher match = Pattern.compile("profileHash.*?([a-f0-9]{64})")
              .matcher(request);
          String hash = match.find() ? match.group(1) : "invalid-profile-hash";
          String content = "{\\\"schemaVersion\\\":\\\"1.0\\\",\\\"profileHash\\\":\\\"" + hash
              + "\\\",\\\"scores\\\":[{\\\"unitId\\\":\\\"argumentacion\\\",\\\"score\\\":80},"
              + "{\\\"unitId\\\":\\\"transferencia\\\",\\\"score\\\":70},"
              + "{\\\"unitId\\\":\\\"claridad\\\",\\\"score\\\":90}]}";
          byte[] payload = ("{\"choices\":[{\"message\":{\"content\":\"" + content
              + "\"}}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}")
              .getBytes(StandardCharsets.UTF_8);
          ex.sendResponseHeaders(200, payload.length);
          ex.getResponseBody().write(payload);
          ex.close();
        });
    server.start();
    var credential = models.create(
        new ProviderCredentialRepository.NewCredential("openai-compatible", "local-" + UUID.randomUUID(), java.util.Map.of(
            "baseUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1"),
            crypto.encrypt("{\"apiKey\":\"sk-local-1234567\"}"), "sk-4567"), TEACHER);
    var deployment = models.createCandidate(credential.id(), descriptorDeModelo("modelo-local"), 3);
    models.markChatVerified(deployment.id());
    models.activate(deployment.id());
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
        .andExpect(status().isNoContent());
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
  void passingRunIsActivatedForTheCourse() throws Exception {
    provider(200, PERFECT);
    var s = publishedGoldenSetAndRubric();
    UUID key = UUID.randomUUID();
    String runId = enqueue(s, key);
    assertThat(enqueue(s, key))
        .as("misma Idempotency-Key devuelve la misma corrida")
        .isEqualTo(runId);
    assertThat(run(s, runId).path("state").asText()).isEqualTo("QUEUED");

    dispatchStabilityGroup();
    assertThat(run(s, runId).path("state").asText()).isEqualTo("PASSED");
    String base = "/api/llm/courses/" + s.course();
    assertThat(
            body(mvc.perform(asHumanTeacher(get(base + "/calibrations"), s.course()))
                    .andExpect(status().isOk()))
                .path("items"))
        .hasSize(3);

    var preview =
        body(
            mvc.perform(
                    asHumanTeacher(
                        post(base + "/calibrations/" + runId + "/activate-preview"), s.course()))
                .andExpect(status().isOk()));
    mvc.perform(
            asHumanTeacher(post(base + "/calibrations/" + runId + "/activate"), s.course())
                .content(
                    "{\"preview_token\":\""
                        + preview.path("preview_token").asText()
                        + "\",\"challenge_ids\":[]}"))
        .andExpect(status().isOk());
    // Back Office lee las corridas como servicio con el alumno delegado, igual que el estado.
    mvc.perform(asTeacher(get(base + "/calibrations"), s.course()))
        .andExpect(status().isOk());
    mvc.perform(asTeacher(get(base + "/active-calibration"), s.course()))
        .andExpect(status().isOk());
    mvc.perform(asTeacher(get(base + "/challenge-calibration-assignments"), s.course()))
        .andExpect(status().isOk());
    mvc.perform(asTeacher(get(base + "/pending-evaluations"), s.course()))
        .andExpect(status().isOk());
  }

  @Test
  void configurableCoursePackIsPublishedAndProducesDynamicCalibrationScores() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    String goldenBase = "/api/llm/courses/" + course + "/golden-sets";
    String goldenId = body(mvc.perform(asHumanTeacher(post(goldenBase), course)
            .content("{\"name\":\"Referencias\"}"))
        .andExpect(status().isCreated())).path("id").asText();
    String scores = "{\"argumentacion\":80,\"transferencia\":70,\"claridad\":90}";
    String caseBody = "{\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"Explico mi solución\"}],"
        + "\"challenge_context\":{\"statement\":\"Resolver el problema\"},"
        + "\"reference_scores\":" + scores + "}";
    for (int i = 0; i < 3; i++) {
      mvc.perform(asHumanTeacher(post(goldenBase + "/" + goldenId + "/cases"), course)
              .content(caseBody))
          .andExpect(status().isCreated());
    }
    mvc.perform(asHumanTeacher(post(goldenBase + "/" + goldenId + "/publish"), course))
        .andExpect(status().isOk());

    String packBase = "/api/llm/courses/" + course + "/rubric-packs";
    String dimensions = "["
        + "{\"key\":\"argumentacion\",\"label\":\"Argumentación\",\"criterion\":\"Sostiene con evidencia\","
        + "\"anchors\":{\"low\":{\"behavior\":\"Bajo\",\"reference_score\":20,\"example\":\"Afirma sin justificar\"},"
        + "\"medium\":{\"behavior\":\"Medio\",\"reference_score\":60,\"example\":\"Justifica parte\"},"
        + "\"high\":{\"behavior\":\"Alto\",\"reference_score\":90,\"example\":\"Relaciona evidencia y decisión\"}},\"weight\":35},"
        + "{\"key\":\"transferencia\",\"label\":\"Transferencia\",\"criterion\":\"Aplica en contexto\","
        + "\"anchors\":{\"low\":{\"behavior\":\"Bajo\",\"reference_score\":20,\"example\":\"No aplica el concepto\"},"
        + "\"medium\":{\"behavior\":\"Medio\",\"reference_score\":60,\"example\":\"Aplica parcialmente\"},"
        + "\"high\":{\"behavior\":\"Alto\",\"reference_score\":90,\"example\":\"Aplica en un contexto nuevo\"}},\"weight\":35},"
        + "{\"key\":\"claridad\",\"label\":\"Claridad\",\"criterion\":\"Comunica claramente\","
        + "\"anchors\":{\"low\":{\"behavior\":\"Bajo\",\"reference_score\":20,\"example\":\"Explicación confusa\"},"
        + "\"medium\":{\"behavior\":\"Medio\",\"reference_score\":60,\"example\":\"Explicación parcialmente clara\"},"
        + "\"high\":{\"behavior\":\"Alto\",\"reference_score\":90,\"example\":\"Explicación clara y ordenada\"}},\"weight\":30}]";
    var pack = body(mvc.perform(asHumanTeacher(post(packBase), course)
            .content("{\"name\":\"Pack dinámico\",\"dimensions\":" + dimensions + "}"))
        .andExpect(status().isCreated()));
    String versionId = pack.path("id").asText();
    assertThat(pack.path("dimensions")).hasSize(3);
    var published = body(mvc.perform(asHumanTeacher(post(packBase + "/" + versionId + "/publish"), course)
            .content("{\"golden_set_version_id\":\"" + goldenId + "\"}"))
        .andExpect(status().isOk()));
    assertThat(published.path("state").asText()).isEqualTo("PUBLISHED");

    modularProvider();
    String calibrationBase = "/api/llm/courses/" + course + "/calibrations";
    var queued = body(mvc.perform(asHumanTeacher(post(calibrationBase), course)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content("{\"rubric_version_id\":\"" + versionId + "\",\"golden_set_version_id\":\""
                + goldenId + "\"}"))
        .andExpect(status().isAccepted()));
    UUID runId = UUID.fromString(queued.path("id").asText());
    dispatchStabilityGroup();

    assertThat(jdbc.queryForObject("select count(*) from llm.calibration_case_results "
        + "where calibration_run_id = ?", Integer.class, runId)).isEqualTo(3);
    String storedScores = jdbc.queryForObject("select model_scores::text from llm.calibration_case_results "
        + "where calibration_run_id = ? limit 1", String.class, runId);
    assertThat(json.readTree(storedScores).fieldNames()).toIterable()
        .containsExactlyInAnyOrder("argumentacion", "transferencia", "claridad");
    assertThat(jdbc.queryForObject("select state::text from llm.calibration_runs where id = ?",
        String.class, runId)).isEqualTo("PASSED");
  }

  @Test
  void deriveGoldenSetStampsPackKeysAndAllowsCompletingAndPublishing() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    String goldenBase = "/api/llm/courses/" + course + "/golden-sets";
    String goldenId = body(mvc.perform(asHumanTeacher(post(goldenBase), course)
            .content("{\"name\":\"Base\"}"))
        .andExpect(status().isCreated())).path("id").asText();
    String unrelatedCaseBody = "{\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"Resuelvo el caso\"}],"
        + "\"challenge_context\":{\"statement\":\"Resolver el problema\"},"
        + "\"reference_scores\":{\"otraclave\":50}}";
    for (int i = 0; i < 3; i++) {
      mvc.perform(asHumanTeacher(post(goldenBase + "/" + goldenId + "/cases"), course)
              .content(unrelatedCaseBody))
          .andExpect(status().isCreated());
    }
    mvc.perform(asHumanTeacher(post(goldenBase + "/" + goldenId + "/publish"), course))
        .andExpect(status().isOk());

    String packBase = "/api/llm/courses/" + course + "/rubric-packs";
    String dimensions = "["
        + "{\"key\":\"foco\",\"label\":\"Foco\",\"criterion\":\"Se mantiene en el tema\","
        + "\"anchors\":{\"low\":{\"behavior\":\"Bajo\",\"reference_score\":20,\"example\":\"Se dispersa\"},"
        + "\"medium\":{\"behavior\":\"Medio\",\"reference_score\":60,\"example\":\"Parcial\"},"
        + "\"high\":{\"behavior\":\"Alto\",\"reference_score\":90,\"example\":\"Sostenido\"}},\"weight\":60},"
        + "{\"key\":\"rigor\",\"label\":\"Rigor\",\"criterion\":\"Justifica con precisión\","
        + "\"anchors\":{\"low\":{\"behavior\":\"Bajo\",\"reference_score\":20,\"example\":\"Sin justificar\"},"
        + "\"medium\":{\"behavior\":\"Medio\",\"reference_score\":60,\"example\":\"Parcial\"},"
        + "\"high\":{\"behavior\":\"Alto\",\"reference_score\":90,\"example\":\"Preciso\"}},\"weight\":40}]";
    var pack = body(mvc.perform(asHumanTeacher(post(packBase), course)
            .content("{\"name\":\"Pack derivado\",\"dimensions\":" + dimensions + "}"))
        .andExpect(status().isCreated()));
    String packVersionId = pack.path("id").asText();

    var derived = body(mvc.perform(
            asHumanTeacher(post(packBase + "/" + packVersionId + "/derive-golden-set"), course)
                .content("{\"golden_set_version_id\":\"" + goldenId + "\"}"))
        .andExpect(status().isCreated()));
    assertThat(derived.path("state").asText()).isEqualTo("DRAFT");
    assertThat(derived.path("prepared_for_rubric_version_id").asText()).isEqualTo(packVersionId);
    assertThat(derived.path("prepared_dimension_keys").elements()).toIterable()
        .extracting(com.fasterxml.jackson.databind.JsonNode::asText)
        .containsExactlyInAnyOrder("foco", "rigor");
    String derivedId = derived.path("id").asText();

    var detail = body(mvc.perform(asHumanTeacher(get(goldenBase + "/" + derivedId), course))
        .andExpect(status().isOk()));
    assertThat(detail.path("cases")).hasSize(3);
    assertThat(detail.path("prepared_for_rubric_version_id").asText()).isEqualTo(packVersionId);
    assertThat(detail.path("prepared_dimension_keys").elements()).toIterable()
        .extracting(com.fasterxml.jackson.databind.JsonNode::asText)
        .containsExactlyInAnyOrder("foco", "rigor");
    for (var caseNode : detail.path("cases")) {
      String caseId = caseNode.path("id").asText();
      String completedCaseBody = "{\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"Resuelvo el caso\"}],"
          + "\"challenge_context\":{\"statement\":\"Resolver el problema\"},"
          + "\"reference_scores\":{\"foco\":70,\"rigor\":80}}";
      mvc.perform(asHumanTeacher(
              org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                  .patch(goldenBase + "/" + derivedId + "/cases/" + caseId), course)
              .content(completedCaseBody))
          .andExpect(status().isOk());
    }

    mvc.perform(asHumanTeacher(post(goldenBase + "/" + derivedId + "/publish"), course))
        .andExpect(status().isOk());

    var published = body(mvc.perform(asHumanTeacher(post(packBase + "/" + packVersionId + "/publish"), course)
            .content("{\"golden_set_version_id\":\"" + derivedId + "\"}"))
        .andExpect(status().isOk()));
    assertThat(published.path("state").asText()).isEqualTo("PUBLISHED");

    // Una nueva versión del Golden Set derivado sigue puntuándose sobre las claves del pack.
    String nextId = body(mvc.perform(
            asHumanTeacher(post(goldenBase + "/" + derivedId + "/next-version"), course))
        .andExpect(status().isCreated())).path("id").asText();
    var next = body(mvc.perform(asHumanTeacher(get(goldenBase + "/" + nextId), course))
        .andExpect(status().isOk()));
    assertThat(next.path("prepared_for_rubric_version_id").asText()).isEqualTo(packVersionId);
    assertThat(next.path("prepared_dimension_keys").elements()).toIterable()
        .extracting(com.fasterxml.jackson.databind.JsonNode::asText)
        .containsExactlyInAnyOrder("foco", "rigor");
    String preparedAt = "select prepared_at::text from llm.golden_set_versions where id = ?::uuid";
    assertThat(jdbc.queryForObject(preparedAt, String.class, nextId))
        .as("la nueva versión conserva la fecha de la derivación")
        .isNotNull()
        .isEqualTo(jdbc.queryForObject(preparedAt, String.class, derivedId));
  }

  @Test
  void aGoldenSetDerivedForAPackOfSomeInstitutionalKeysIsScoredOnThoseKeys() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    String goldenBase = "/api/llm/courses/" + course + "/golden-sets";
    String goldenId = body(mvc.perform(asHumanTeacher(post(goldenBase), course)
            .content("{\"name\":\"Base\"}"))
        .andExpect(status().isCreated())).path("id").asText();
    String institutionalCase = caseBody("{\"AUTONOMY\":80,\"CLARITY\":70,\"PROGRESSION\":60,"
        + "\"COMPLIANCE\":90,\"EFFICIENCY\":50}");
    for (int i = 0; i < 3; i++) {
      mvc.perform(asHumanTeacher(post(goldenBase + "/" + goldenId + "/cases"), course)
              .content(institutionalCase))
          .andExpect(status().isCreated());
    }
    mvc.perform(asHumanTeacher(post(goldenBase + "/" + goldenId + "/publish"), course))
        .andExpect(status().isOk());
    String packBase = "/api/llm/courses/" + course + "/rubric-packs";
    String packVersionId = body(mvc.perform(asHumanTeacher(post(packBase), course)
            .content("{\"name\":\"Pack institucional parcial\",\"dimensions\":["
                + packDimension("AUTONOMY", 60) + "," + packDimension("CLARITY", 40) + "]}"))
        .andExpect(status().isCreated())).path("id").asText();
    String derivedId = body(mvc.perform(
            asHumanTeacher(post(packBase + "/" + packVersionId + "/derive-golden-set"), course)
                .content("{\"golden_set_version_id\":\"" + goldenId + "\"}"))
        .andExpect(status().isCreated())).path("id").asText();
    String cases = goldenBase + "/" + derivedId + "/cases";

    mvc.perform(asHumanTeacher(post(cases), course)
            .content(caseBody("{\"AUTONOMY\":70,\"CLARITY\":80}")))
        .andExpect(status().isCreated());
    mvc.perform(asHumanTeacher(post(cases), course)
            .content(caseBody("{\"AUTONOMY\":70}")))
        .andExpect(status().isBadRequest());
  }

  private static String caseBody(String referenceScores) {
    return "{\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"Resuelvo el caso\"}],"
        + "\"challenge_context\":{\"statement\":\"Resolver el problema\"},"
        + "\"reference_scores\":" + referenceScores + "}";
  }

  private static String packDimension(String key, int weight) {
    return "{\"key\":\"" + key + "\",\"label\":\"" + key + "\",\"criterion\":\"Criterio\","
        + "\"anchors\":{\"low\":{\"behavior\":\"Bajo\",\"reference_score\":20,\"example\":\"Bajo\"},"
        + "\"medium\":{\"behavior\":\"Medio\",\"reference_score\":60,\"example\":\"Medio\"},"
        + "\"high\":{\"behavior\":\"Alto\",\"reference_score\":90,\"example\":\"Alto\"}},"
        + "\"weight\":" + weight + "}";
  }

  @Test
  void activationPersistsBaselineWithAuthenticatedActorAndRunTargets() throws Exception {
    provider(200, PERFECT);
    var s = publishedGoldenSetAndRubric();
    String runId = enqueue(s, UUID.randomUUID());
    dispatchStabilityGroup();
    String base = "/api/llm/courses/" + s.course();
    var preview =
        body(
            mvc.perform(
                    asHumanTeacher(
                        post(base + "/calibrations/" + runId + "/activate-preview"), s.course()))
                .andExpect(status().isOk()));
    mvc.perform(
            asHumanTeacher(post(base + "/calibrations/" + runId + "/activate"), s.course())
                .content(
                    "{\"preview_token\":\""
                        + preview.path("preview_token").asText()
                        + "\",\"challenge_ids\":[]}"))
        .andExpect(status().isOk());

    UUID run = UUID.fromString(runId);
    UUID baselineId =
        jdbc.queryForObject(
            "select baseline_id from llm.calibration_course_baselines where course_id=? and"
                + " calibration_run_id=?",
            UUID.class,
            s.course(),
            run);
    assertThat(
            jdbc.queryForObject(
                "select created_by_user_id from llm.calibration_course_baselines where"
                    + " baseline_id=?",
                UUID.class,
                baselineId))
        .as("el actor persistido debe ser el docente autenticado, no el id de baseline")
        .isEqualTo(TEACHER);
    String snapshot =
        jdbc.queryForObject(
            "select snapshot::text from llm.calibration_course_baselines where baseline_id=?",
            String.class,
            baselineId);
    assertThat(snapshot)
        .contains(s.course().toString(), runId, s.rubricId(), s.goldenSetId());
    var baseline = hierarchy.findBaseline(s.course(), run);
    assertThat(baseline).isPresent();
    assertThat(baseline.orElseThrow().id()).isEqualTo(baselineId);

    var secondPreview =
        body(
            mvc.perform(
                    asHumanTeacher(
                        post(base + "/calibrations/" + runId + "/activate-preview"), s.course()))
                .andExpect(status().isOk()));
    mvc.perform(
            asHumanTeacher(post(base + "/calibrations/" + runId + "/activate"), s.course())
                .content(
                    "{\"preview_token\":\""
                        + secondPreview.path("preview_token").asText()
                        + "\",\"challenge_ids\":[]}"))
        .andExpect(status().isOk());
    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.calibration_course_baselines where course_id=? and"
                    + " calibration_run_id=?",
                Integer.class,
                s.course(),
                run))
        .as("reactivar la misma corrida no duplica la baseline (course_id, calibration_run_id)")
        .isEqualTo(1);
  }

  @Test
  void activationWithUnknownTokenIsRejected() throws Exception {
    provider(200, PERFECT);
    var s = publishedGoldenSetAndRubric();
    String runId = enqueue(s, UUID.randomUUID());
    dispatchStabilityGroup();
    mvc.perform(
            asHumanTeacher(
                    post("/api/llm/courses/" + s.course() + "/calibrations/" + runId + "/activate"),
                    s.course())
                .content("{\"preview_token\":\"token-inventado\",\"challenge_ids\":[]}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("CALIBRATION_PREVIEW_INVALID"))
        .andExpect(jsonPath("$.detail").value("Confirmación de migración inválida"));
  }

  @Test
  void calibratingWithVersionsThatAreNotPublishedInTheCourseSaysSoWithACode() throws Exception {
    provider(200, PERFECT);
    var s = publishedGoldenSetAndRubric();
    // Versiones publicadas, pero de otro curso.
    UUID other = UUID.randomUUID();
    mvc.perform(
            asHumanTeacher(post("/api/llm/courses/" + other + "/calibrations"), other)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content("{\"rubric_version_id\":\"" + s.rubricId()
                    + "\",\"golden_set_version_id\":\"" + s.goldenSetId() + "\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("CALIBRATION_VERSIONS_NOT_PUBLISHED"));
  }

  @Test
  void runWithLargeErrorFailsTheThreshold() throws Exception {
    provider(200, BAD);
    var s = publishedGoldenSetAndRubric();
    String runId = enqueue(s, UUID.randomUUID());
    dispatchStabilityGroup();
    assertThat(run(s, runId).path("state").asText()).isEqualTo("FAILED");
  }

  @Test
  void malformedModelAnswerIsDiagnosed() throws Exception {
    provider(200, "no soy json");
    var s = publishedGoldenSetAndRubric();
    String runId = enqueue(s, UUID.randomUUID());
    dispatchStabilityGroup();
    var run = run(s, runId);
    assertThat(run.path("state").asText()).isEqualTo("FAILED");
  }

  @Test
  void providerErrorsAreClassified() throws Exception {
    provider(503, "");
    var s = publishedGoldenSetAndRubric();
    String runId = enqueue(s, UUID.randomUUID());
    dispatchStabilityGroup();
    assertThat(run(s, runId).path("state").asText()).isEqualTo("FAILED");
  }

  @Test
  void calibrationRequestsAreValidated() throws Exception {
    UUID c = UUID.randomUUID();
    ownCourse(c);
    mvc.perform(asHumanTeacher(post("/api/llm/courses/" + c + "/calibrations"), c).content("{}"))
        .andExpect(status().isBadRequest());
    mvc.perform(asHumanTeacher(get("/api/llm/courses/" + c + "/calibrations/" + UUID.randomUUID()), c))
        .andExpect(status().isNotFound());
  }

  @Autowired ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService workflow;

  @Test
  void incompleteGoldenSetIsRejected() throws Exception {
    provider(200, PERFECT);
    UUID c = UUID.randomUUID();
    ownCourse(c);
    String gbase = "/api/llm/courses/" + c + "/golden-sets";
    String gid =
        body(mvc.perform(asHumanTeacher(post(gbase), c).content("{\"name\":\"B\"}"))
                .andExpect(status().isCreated()))
            .path("id")
            .asText();
    mvc.perform(asHumanTeacher(post(gbase + "/" + gid + "/cases"), c).content(GoldenSetFlowIT.CASE))
        .andExpect(status().isCreated());

    String rid =
        body(mvc.perform(
                    asHumanTeacher(post("/api/llm/courses/" + c + "/rubrics"), c)
                        .content(
                            "{\"template_version_id\":\"10000000-0000-0000-0000-000000000002\",\"name\":\"R\"}"))
                .andExpect(status().isCreated()))
            .path("id")
            .asText();
    mvc.perform(asHumanTeacher(post("/api/llm/courses/" + c + "/rubrics/" + rid + "/publish"), c))
        .andExpect(status().isNoContent());

    String reqBody = "{\"rubric_version_id\":\"" + rid + "\",\"golden_set_version_id\":\"" + gid + "\"}";
    mvc.perform(
            asHumanTeacher(post("/api/llm/courses/" + c + "/calibrations"), c)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content(reqBody))
        .andExpect(status().isBadRequest())
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.error")
                .value("validation_error"));
  }

  @Test
  void expirationByNewRubricKeepsHistoryAndRejectsEvaluations() throws Exception {
    provider(200, PERFECT);
    var s = publishedGoldenSetAndRubric();
    String runId = enqueue(s, UUID.randomUUID());
    dispatchStabilityGroup();
    String base = "/api/llm/courses/" + s.course();
    var preview =
        body(
            mvc.perform(
                    asHumanTeacher(
                        post(base + "/calibrations/" + runId + "/activate-preview"), s.course()))
                .andExpect(status().isOk()));
    mvc.perform(
            asHumanTeacher(post(base + "/calibrations/" + runId + "/activate"), s.course())
                .content(
                    "{\"preview_token\":\""
                        + preview.path("preview_token").asText()
                        + "\",\"challenge_ids\":[]}"))
        .andExpect(status().isOk());

    UUID challenge = UUID.randomUUID();
    jdbc.update(
        "insert into llm.challenge_calibration_assignments(challenge_id, course_id,"
            + " calibration_run_id) values (?, ?, ?)",
        challenge,
        s.course(),
        UUID.fromString(runId));

    workflow.queue(UUID.randomUUID(), challenge, UUID.randomUUID());
    int pending1 =
        jdbc.queryForObject(
            "select count(*) from llm.pending_evaluations where assignment_challenge_id=?",
            Integer.class,
            challenge);
    assertThat(pending1).isZero();

    String newRid =
        body(mvc.perform(
                    asHumanTeacher(
                        post(base + "/rubrics/" + s.rubricId() + "/next-version"), s.course()))
                .andExpect(status().isCreated()))
            .path("id")
            .asText();
    mvc.perform(asHumanTeacher(post(base + "/rubrics/" + newRid + "/publish"), s.course()))
        .andExpect(status().isNoContent());

    var run = run(s, runId);
    assertThat(run.path("state").asText()).isEqualTo("EXPIRED");
    assertThat(run.path("expiration_reason").asText()).isEqualTo("NEW_RUBRIC_VERSION");
    assertThat(run.path("mae_final").isNull()).isFalse();

    workflow.queue(UUID.randomUUID(), challenge, UUID.randomUUID());
    int pending2 =
        jdbc.queryForObject(
            "select count(*) from llm.pending_evaluations where assignment_challenge_id=?",
            Integer.class,
            challenge);
    assertThat(pending2).isOne();
  }

  /**
   * Descriptor mínimo para registrar un candidato en los tests (el SPI pide el modelo completo).
   */
  private static ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor descriptorDeModelo(
      String modelId) {
    return new ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor(
        modelId,
        modelId,
        null,
        new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities(
            true, true, true, true, true, true, false, false, false),
        java.util.Map.of());
  }
}
