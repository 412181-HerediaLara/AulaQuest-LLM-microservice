package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationRunWorker;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class PlatformCalibrationIT extends AbstractIntegrationIT {
  static final String PERFECT =
      "{\\\"AUTONOMY\\\":85,\\\"CLARITY\\\":90,\\\"PROGRESSION\\\":88,\\\"COMPLIANCE\\\":92,\\\"EFFICIENCY\\\":85}";

  /**
   * Puntajes muy por debajo de la referencia (5 vs 85+): cada dimensión excede la tolerancia
   * PAR-14.
   */
  static final String BAD =
      "{\\\"AUTONOMY\\\":5,\\\"CLARITY\\\":5,\\\"PROGRESSION\\\":5,\\\"COMPLIANCE\\\":5,\\\"EFFICIENCY\\\":5}";

  @Autowired ProviderCredentialRepository models;
  @Autowired EncryptedSecretService crypto;
  @Autowired CalibrationRunWorker worker;
  @Autowired CalibrationRunRepository runs;
  HttpServer server;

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
            + "(policy_id, function_key, period_kind, max_calls, max_tokens, max_cost_usd, reason) "
            + "values (?, 'EVALUATOR', 'UTC_DAY', 100000, 100000000, 100000.0, 'Platform Calibration IT')",
        UUID.randomUUID());
  }

  @AfterEach
  void stop() {
    if (server != null) {
      server.stop(0);
    }
  }

  /** Convierte el mapa plano histórico (PERFECT/BAD) al contrato WP10-B
   * (schemaVersion/profileHash/scores[]) con el profileHash real exigido por el prompt,
   * o devuelve {@code null} si el contenido no es ese formato. */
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
              var match = java.util.regex.Pattern.compile("profileHash.*?([a-f0-9]{64})")
                  .matcher(request);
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
            new ProviderCredentialRepository.NewCredential("openai-compatible", "local-platform", java.util.Map.of(
                "baseUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1"), crypto.encrypt("{\"apiKey\":\"sk-local-1234567\"}"), "sk-4567"), TEACHER);
    var dep = models.createCandidate(cred.id(), descriptorDeModelo("modelo-local-platform"), 3);
    models.markChatVerified(dep.id());
    models.selectForCalibration(dep.id());
  }

  private static final String PLATFORM_TRANSCRIPT =
      "[{\"role\":\"STUDENT\",\"content\":\"¿Cómo calculo la complejidad de una búsqueda"
          + " binaria?\"}]";
  private static final String PLATFORM_CONTEXT =
      "{\"statement\":\"Explicar complejidad logarítmica\",\"expectedKeyPoints\":[\"mitad\",\"O(log"
          + " n)\"]}";
  private static final String PLATFORM_SCORES =
      "{\"AUTONOMY\":85,\"CLARITY\":90,\"PROGRESSION\":88,\"COMPLIANCE\":92,\"EFFICIENCY\":85}";

  /**
   * Golden set PLATFORM publicado con casos, como lo dejaría el template admin que no llegó a
   * existir.
   */
  private UUID seedPlatformGoldenSet() {
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update(
        """
        insert into llm.golden_set_families (id, scope, course_id, name, created_by_user_id)
        values (?, 'PLATFORM', null, 'Golden set institucional de prueba', ?)""",
        family,
        TEACHER);
    jdbc.update(
        """
insert into llm.golden_set_versions (id, family_id, version_no, state, revision, created_by_user_id, published_at)
values (?, ?, 1, 'PUBLISHED', 1, ?, now())""",
        version,
        family,
        TEACHER);
    for (int i = 0; i < 3; i++) {
      jdbc.update(
          """
insert into llm.golden_set_cases (id, golden_set_version_id, case_order, review_state, transcript, challenge_context, author, reference_scores)
values (?, ?, ?, 'REVIEWED', cast(? as jsonb), cast(? as jsonb), 'Docente', cast(? as jsonb))""",
          UUID.randomUUID(),
          version,
          i,
          PLATFORM_TRANSCRIPT,
          PLATFORM_CONTEXT,
          PLATFORM_SCORES);
    }
    return version;
  }

  @Test
  void platformCalibrationActivatesTarget() throws Exception {
    provider(200, PERFECT);

    // Seed platform rubric and golden set
    UUID rid =
        UUID.fromString(
            "10000000-0000-0000-0000-000000000002"); // already seeded globally by migrations

    // No existe endpoint admin de templates de golden sets (nunca se implementó junto con el
    // controller institucional): la evidencia PLATFORM publicada se siembra directo, igual que la
    // suite siembra otros estados globales (assignments de calibración, profiles, deployments).
    UUID gid = seedPlatformGoldenSet();

    mvc.perform(
            asHumanAdmin(post("/api/llm/admin/institutional-calibration/profile"))
                .content(
                    "{\"rubric_version_id\":\"" + rid + "\",\"golden_set_version_id\":\"" + gid + "\"}"))
        .andExpect(status().isOk());

    UUID key = UUID.randomUUID();
    String runId =
        body(mvc.perform(
                    asHumanAdmin(post("/api/llm/admin/institutional-calibration/runs"))
                        .header("Idempotency-Key", key.toString()))
                .andExpect(status().isAccepted()))
            .path("id")
            .asText();

    dispatchUntilFinished(runId);

    var detail =
        body(
            mvc.perform(asHumanAdmin(get("/api/llm/admin/institutional-calibration/runs/" + runId)))
                .andExpect(status().isOk()));
    assertThat(detail.path("run").path("state").asText()).isEqualTo("PASSED");
    assertThat(detail.path("dimension_errors").isEmpty()).isFalse();

    var runsList =
        body(
            mvc.perform(asHumanAdmin(get("/api/llm/admin/institutional-calibration/runs")))
                .andExpect(status().isOk()));
    // La lista institucional es global y CalibrationPersistenceIT deja su propia corrida PLATFORM
    // en
    // la BD compartida: se verifica que la corrida recién creada esté en el listado y sea la más
    // reciente (order by created_at desc), sin asumir un inventario exacto de una.
    var platformIds =
        java.util.stream.StreamSupport.stream(runsList.path("items").spliterator(), false)
            .map(n -> n.path("id").asText())
            .toList();
    assertThat(platformIds).first().isEqualTo(runId);

    var activeOpt =
        models.deployments().stream().filter(d -> "ACTIVE".equals(d.state())).findFirst();
    assertThat(activeOpt).isPresent();
    assertThat(activeOpt.get().providerKey()).isEqualTo("openai-compatible");
  }

  @Test
  void platformCalibrationFailedRunExcludesCandidate() throws Exception {
    provider(200, BAD);

    UUID rid =
        UUID.fromString(
            "10000000-0000-0000-0000-000000000002"); // already seeded globally by migrations
    UUID gid = seedPlatformGoldenSet();

    mvc.perform(
            asHumanAdmin(post("/api/llm/admin/institutional-calibration/profile"))
                .content(
                    "{\"rubric_version_id\":\"" + rid + "\",\"golden_set_version_id\":\"" + gid + "\"}"))
        .andExpect(status().isOk());

    UUID key = UUID.randomUUID();
    String runId =
        body(mvc.perform(
                    asHumanAdmin(post("/api/llm/admin/institutional-calibration/runs"))
                        .header("Idempotency-Key", key.toString()))
                .andExpect(status().isAccepted()))
            .path("id")
            .asText();

    dispatchUntilFinished(runId);

    var detail =
        body(
            mvc.perform(
                    asHumanAdmin(
                        get("/api/llm/admin/institutional-calibration/runs/" + runId)))
                .andExpect(status().isOk()));
    // Fuera de tolerancia → FAILED, con el desvío expuesto por dimensión.
    assertThat(detail.path("run").path("state").asText()).isEqualTo("FAILED");
    assertThat(detail.path("dimension_errors")).hasSize(5);

    // El modelo FAILED deja de ser candidato: no queda en el target global de calibración y no
    // puede elegirse en una calibración posterior (ni de plataforma ni de curso). `provider()`
    // resetea el target global antes de marcar al candidato, así que la aserción es determinística
    // aunque los demás ITs dejen deployments en la BD compartida.
    assertThat(models.calibrationTarget()).isEmpty();
  }

  private static ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor descriptorDeModelo(
      String modelId) {
    return new ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor(
        modelId,
        modelId,
        null,
        new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities(
            true, true, true, true, true, true, false, false),
        java.util.Map.of());
  }

  @Test
  void institutionalRunThatDoesNotExistResponds404NotFound() throws Exception {
    var problem =
        body(
            mvc.perform(
                    asHumanAdmin(
                        get("/api/llm/admin/institutional-calibration/runs/" + UUID.randomUUID())))
                .andExpect(status().isNotFound()));

    assertThat(problem.path("error").asText()).isEqualTo("not_found");
  }

  private void dispatchUntilFinished(String runId) {
    UUID id = UUID.fromString(runId);
    await()
        .atMost(Duration.ofSeconds(20))
        .pollInterval(Duration.ofMillis(100))
        .untilAsserted(
            () -> {
              var run = runs.byId(id).orElseThrow();
              if ("QUEUED".equals(run.state())) {
                worker.dispatch();
              }
              assertThat(runs.byId(id).orElseThrow().state())
                  .isIn("PASSED", "FAILED", "CANCELLED");
            });
  }
}
