package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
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
import org.springframework.test.context.TestPropertySource;

// Los casos de promoción a EVALUATOR necesitan el interruptor, apagado por defecto.
@TestPropertySource(properties = {"llm.calibrations.promote-evaluator.enabled=true", "llm.calibration.verdict.max-mean-error=3.5", "llm.calibration.verdict.max-dimension-error=8"})
class PlatformCalibrationIT extends AbstractIntegrationIT {
  static final String PERFECT =
      "{\\\"AUTONOMY\\\":85,\\\"CLARITY\\\":90,\\\"PROGRESSION\\\":88,\\\"COMPLIANCE\\\":92,\\\"EFFICIENCY\\\":85}";

  /**
   * Puntajes muy por debajo de la referencia (5 vs 85+): cada dimensión excede la tolerancia
   * PAR-14.
   */
  static final String BAD =
      "{\\\"AUTONOMY\\\":5,\\\"CLARITY\\\":5,\\\"PROGRESSION\\\":5,\\\"COMPLIANCE\\\":5,\\\"EFFICIENCY\\\":5}";

  /** Respuesta del evaluador de intentos (no de calibración): nota y justificación por dimensión. */
  static final String ATTEMPT_REPLY = "{\\\"autonomy\\\":80,\\\"clarity\\\":80,\\\"progression\\\":80,"
      + "\\\"compliance\\\":80,\\\"efficiency\\\":80,\\\"confidence\\\":0.8,\\\"justification\\\":{"
      + "\\\"autonomy\\\":\\\"Intenta solo\\\",\\\"clarity\\\":\\\"Se entiende\\\","
      + "\\\"progression\\\":\\\"Avanza\\\",\\\"compliance\\\":\\\"Respeta la consigna\\\","
      + "\\\"efficiency\\\":\\\"Pocas vueltas\\\"}}";

  /** Respuesta del evaluador de intentos en el formato del equipo (nivel, puntaje y cita del turno 0). */
  static final String ATTEMPT_TEAM_REPLY = "{\\\"schemaVersion\\\":\\\"team-1.0\\\",\\\"dimensions\\\":["
      + java.util.stream.Stream.of("autonomy", "clarity", "progression", "compliance", "efficiency")
          .map(key -> "{\\\"unitId\\\":\\\"" + key + "\\\",\\\"level\\\":\\\"high\\\","
              + "\\\"score\\\":80,\\\"citation\\\":{\\\"turn\\\":0,\\\"text\\\":\\\"no entiendo\\\"}}")
          .collect(java.util.stream.Collectors.joining(","))
      + "]}";

  @Autowired ProviderCredentialRepository models;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService attempts;
  @Autowired EncryptedSecretService crypto;
  @Autowired CalibrationRunWorker worker;
  @Autowired CalibrationRunRepository runs;
  HttpServer server;
  /** Candidato que calibra el test. */
  UUID candidate;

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
            + "values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'EVALUATOR', 'UTC_DAY', 100000, 100000000, 100000.0, 'Platform Calibration IT')",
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
    provider(status, content, true);
  }

  private void provider(int status, String content, boolean chatVerified) throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/v1/chat/completions",
        ex -> {
          String request = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          String responseContent = content;
          // Discriminador de fixture: el prompt de calibración pide el envelope WP10-B
          // (`schemaVersion`); el del intento (que usa el evaluador real) no. El `profileHash` solo
          // aparece en el prompt institucional: en el de curso lo pone el servidor. Si el prompt del
          // intento empezara a pedir `schemaVersion`, este test serviría el fixture de calibración.
          if (status == 200 && request.contains("team-1.0")) {
            responseContent = ATTEMPT_TEAM_REPLY;
          } else if (status == 200 && !request.contains("schemaVersion")) {
            responseContent = ATTEMPT_REPLY;
          } else if (status == 200) {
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
    // La base es compartida: otros ITs dejan un evaluador vigente, un objetivo
    // o la tarjeta 3 con un modelo de otra organización (o sin key), y el
    // freno del repositorio rechazaría el alta y la selección con 409. Se
    // liberan como ya lo hacían createCandidate y selectForCalibration.
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE', calibration_target=false"
        + " where evaluator_state='ACTIVE' or calibration_target");
    jdbc.update("update llm.model_deployments set candidate_archived_at=now(), candidate_slot=null"
        + " where candidate_slot=3 and candidate_archived_at is null");
    var cred =
        models.create(
            new ProviderCredentialRepository.NewCredential("openai-compatible", "local-platform-" + java.util.UUID.randomUUID(), java.util.Map.of(
                "baseUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1"), crypto.encrypt("{\"apiKey\":\"sk-local-1234567\"}"), "sk-4567"), TEACHER);
    var dep = models.createCandidate(cred.id(), descriptorDeModelo("modelo-local-platform"), 3);
    if (chatVerified) {
      models.markChatVerified(dep.id());
    }
    models.selectForCalibration(dep.id());
    candidate = dep.id();
  }

  private UUID evaluatorAssignment() {
    return jdbc.queryForObject(
        "select model_deployment_id from llm.function_model_config where function='evaluator'",
        UUID.class);
  }

  private String runInstitutionalCalibration() throws Exception {
    UUID rid = UUID.fromString("10000000-0000-0000-0000-000000000002");
    UUID gid = seedPlatformGoldenSet();
    mvc.perform(
            asHumanAdmin(post("/api/llm/admin/institutional-calibration/profile"))
                .content(
                    "{\"rubric_version_id\":\"" + rid + "\",\"golden_set_version_id\":\"" + gid + "\"}"))
        .andExpect(status().isOk());
    String runId =
        body(mvc.perform(
                    asHumanAdmin(post("/api/llm/admin/institutional-calibration/runs"))
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isAccepted()))
            .path("id")
            .asText();
    dispatchUntilFinished(runId);
    return runs.byId(UUID.fromString(runId)).orElseThrow().state();
  }

  @Test
  void passedInstitutionalCalibrationAssignsTheCandidateToEvaluator() throws Exception {
    provider(200, PERFECT);
    assertThat(evaluatorAssignment()).isNotEqualTo(candidate);

    assertThat(runInstitutionalCalibration()).isEqualTo("PASSED");

    assertThat(evaluatorAssignment()).isEqualTo(candidate);
    assertThat(jdbc.queryForObject(
        "select enabled from llm.function_model_config where function='evaluator'", Boolean.class))
        .isTrue();
  }

  // Elegir un candidato que no se puede activar (sin tarjeta) es 409 y deja
  // elegido el que ya estaba: el borrado del target va en la misma transacción.
  @Test
  void rejectingACandidateWithoutASlotKeepsTheCurrentCalibrationTarget() throws Exception {
    provider(200, PERFECT);
    var unslotted = models.createCandidate(
        models.deployment(candidate).orElseThrow().credentialId(), descriptorDeModelo("modelo-sin-tarjeta"), 2);
    models.archiveCandidate(unslotted.id());

    assertThatThrownBy(() -> models.selectForCalibration(unslotted.id()))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo("LLM_CANDIDATE_NOT_FOUND"));

    assertThat(models.calibrationTarget()).map(ProviderCredentialRepository.Deployment::id)
        .contains(candidate);
  }

  @Test
  void anAttemptClosedAfterThePassedCalibrationIsScoredByTheCalibratedModel() throws Exception {
    provider(200, PERFECT);
    assertThat(runInstitutionalCalibration()).isEqualTo("PASSED");
    UUID attemptId = UUID.randomUUID();
    var transcript = new com.fasterxml.jackson.databind.ObjectMapper().createArrayNode();
    transcript.addObject().put("role", "student").put("content", "no entiendo mi recursión");

    // El curso del intento es propio de la organización de test: la evaluación lo confirma antes de puntuar.
    UUID course = UUID.randomUUID();
    ownCourse(course);
    attempts.evaluate(new ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService
        .ClosedAttempt(attemptId, course, UUID.randomUUID(), UUID.randomUUID(), transcript));

    await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject(
        "select count(*) from llm.event_outbox where event_type='SCORE_CALCULATED' and message_key=?",
        Integer.class, attemptId.toString())).isEqualTo(1));
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where function_key='EVALUATOR' and model=?",
        Integer.class, "modelo-local-platform")).isPositive();
  }

  @Test
  void theDemoSeedLeavesAnInstitutionalGoldenSetTheProfileAccepts() {
    var seed = new ar.edu.utn.frc.tup.piv.llm.configuration.InstitutionalCalibrationDemoSeed(
        new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.InstitutionalGoldenSetSeedRepository(
            jdbc),
        runs, new com.fasterxml.jackson.databind.ObjectMapper(), TestOrganization.ID);
    seed.run(null);
    seed.run(null);

    UUID version = jdbc.queryForObject("select v.id from llm.golden_set_versions v join"
        + " llm.golden_set_families f on f.id=v.family_id where f.scope='PLATFORM' and f.name like 'DEMO%'",
        UUID.class);
    assertThat(jdbc.queryForObject("select count(*) from llm.golden_set_cases where golden_set_version_id=?",
        Integer.class, version)).isEqualTo(5);
    runs.profile(TestOrganization.ID, version, UUID.fromString("10000000-0000-0000-0000-000000000002"), TEACHER);
    assertThat(runs.profile(TestOrganization.ID).orElseThrow().goldenSetVersionId()).isEqualTo(version);
  }

  @Test
  void failedInstitutionalCalibrationKeepsTheCurrentEvaluator() throws Exception {
    provider(200, BAD);
    UUID before = evaluatorAssignment();

    assertThat(runInstitutionalCalibration()).isEqualTo("FAILED");

    assertThat(evaluatorAssignment()).isEqualTo(before);
  }

  @Test
  void passedCalibrationCountsAsChatVerificationForAnUntestedCandidate() throws Exception {
    provider(200, PERFECT, false);

    assertThat(runInstitutionalCalibration()).isEqualTo("PASSED");

    assertThat(evaluatorAssignment()).isEqualTo(candidate);
    assertThat(jdbc.queryForObject(
        "select chat_verified_at is not null and evaluator_state='ACTIVE' from llm.model_deployments"
            + " where id=?", Boolean.class, candidate))
        .isTrue();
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
        insert into llm.golden_set_families (id, scope, course_id, name, created_by_user_id, organization_id)
        values (?, 'PLATFORM', null, 'Golden set institucional de prueba', ?, 'a0000000-0000-4000-8000-000000000001')""",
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
    var pagedList =
        body(
            mvc.perform(
                    asHumanAdmin(
                        get("/api/llm/admin/institutional-calibration/runs?limit=1&offset=0")))
                .andExpect(status().isOk()));
    assertThat(pagedList.path("items")).hasSize(1);
    assertThat(pagedList.path("limit").asInt()).isEqualTo(1);
    assertThat(pagedList.path("total").asLong()).isEqualTo(runsList.path("items").size());
    mvc.perform(asHumanAdmin(get("/api/llm/admin/institutional-calibration/runs?limit=0")))
        .andExpect(status().isBadRequest());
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
            true, true, true, true, true, true, false, false, false),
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
