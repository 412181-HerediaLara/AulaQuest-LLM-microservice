package ar.edu.utn.frc.tup.piv.llm.harness;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationRunWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessCheckpoint.ReferenceRecord;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessCheckpoint.RunRecord;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.GoldenKind;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.Provider;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.Variant;
import ar.edu.utn.frc.tup.piv.llm.it.AbstractIntegrationIT;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Arnés de medición de la meta de calibración (WS-J): corre tandas de calibraciones de punta a
 * punta por el camino real (API, cola, {@code CalibrationRunWorker}, {@code RealCalibrationExecutor})
 * y registra el resultado de cada corrida en un checkpoint reanudable.
 *
 * <p>Nombre a propósito fuera de los patrones {@code *IT} y {@code *Test}: Failsafe y Surefire no lo
 * levantan en {@code mvn verify}. Además está condicionado a {@code -Dharness=true}. Ver
 * {@code docs/06-operacion-calidad-y-pruebas/08-arnes-medicion-calibracion.md}.
 *
 * <p>Con {@code harness.provider=real} usa la variable de entorno {@code OPENCODE_API_KEY} y gasta
 * cuota real: no correrlo sin una tanda aprobada.
 */
@EnabledIfSystemProperty(named = "harness", matches = "true")
@Tag("harness")
class CalibrationHarnessRunner extends AbstractIntegrationIT {

  private static final Logger LOG = LoggerFactory.getLogger(CalibrationHarnessRunner.class);

  /** Base OpenAI-compatible de OpenCode Go (ver docs/contracts/equipos/frontend-angular.md). */
  static final String OPENCODE_BASE_URL = "https://opencode.ai/inference/go/openai/v1";
  static final String OPENCODE_SESSION_HEADER = "x-opencode-session";
  static final String OPENCODE_KEY_ENV = "OPENCODE_API_KEY";

  /**
   * Código con el que una corrida termina sin cumplir umbrales (veredicto, no falla técnica). Es el
   * valor de {@code CalibrationVerdict.CODE}, que es package-private en {@code application.service}.
   */
  static final String VERDICT_CODE = "PAR14_NOT_MET";

  private static final Duration RUN_TIMEOUT = Duration.ofMinutes(10);
  private static final ProviderCapabilities CALIBRATION_CAPABILITIES =
      new ProviderCapabilities(true, true, true, true, true, true, false, false, false);

  @Autowired ProviderCredentialRepository credentials;
  @Autowired CalibrationRunWorker worker;
  @Autowired CalibrationRunRepository calibrationRuns;

  /** Permiso de calibración de Cursos: no está levantado en tests, así que se resuelve como ALLOWED. */
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  /** Borrador creado desde el bundle y corrida lanzada desde él. */
  private record Launched(UUID course, String draftId, String runId) { }

  /** Corte ordenado de la tanda: el mensaje va al reporte. */
  private static final class StopTanda extends Exception {
    private static final long serialVersionUID = 1L;

    StopTanda(String message) {
      super(message);
    }
  }

  @BeforeEach
  void permitirCalibracion() {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  @Test
  void correrTanda() throws Exception {
    HarnessSettings settings = HarnessSettings.fromSystemProperties();
    Files.createDirectories(settings.reportDir());
    HarnessCheckpoint checkpoint = HarnessCheckpoint.load(settings.checkpoint());

    String secrets;
    String baseUrl;
    HarnessFakeProvider fake = null;
    if (settings.provider() == Provider.REAL) {
      String key = System.getenv(OPENCODE_KEY_ENV);
      if (key == null || key.isBlank()) {
        throw new IllegalStateException("Falta la variable de entorno " + OPENCODE_KEY_ENV
            + " para harness.provider=real. No se corre la tanda sin credencial.");
      }
      secrets = json.writeValueAsString(Map.of("apiKey", key));
      baseUrl = OPENCODE_BASE_URL;
    } else {
      fake = new HarnessFakeProvider(settings.seed(), settings.fake());
      for (String name : settings.sets()) {
        ObjectNode set = HarnessGoldenSets.load(name);
        List<String> snippets = HarnessGoldenSets.snippets(set);
        List<Map<String, Integer>> truth = HarnessGoldenSets.teacherScores(set);
        for (int i = 0; i < snippets.size(); i++) {
          fake.register(snippets.get(i), truth.get(i));
        }
      }
      secrets = "{\"apiKey\":\"sk-harness-fake\"}";
      baseUrl = fake.baseUrl();
    }

    Context ctx = new Context(settings, secrets, baseUrl, fake);
    String stop = null;
    try {
      for (Variant variant : settings.variants()) {
        if (settings.golden() == GoldenKind.NOISE) {
          ensureReferences(ctx, checkpoint, variant);
        }
        String key = keyOf(settings, variant);
        while (checkpoint.countFor(key) < settings.runs()) {
          requireBudget(settings, checkpoint);
          int index = checkpoint.countFor(key) + 1;
          String setName = settings.sets().get((index - 1) % settings.sets().size());
          RunRecord record = runOnce(ctx, checkpoint, variant, key, index, setName);
          checkpoint.add(record);
          LOG.info("Corrida {} de {} [{} · {}]: {} ({} llamadas, {} ms) {}", record.index(), settings.runs(),
              variant.label(), setName, record.category(), record.calls(), record.durationMs(),
              record.promptCheck());
          if (checkpoint.trailingRateLimits() >= 2) {
            throw new StopTanda("Corte por 429 sostenido: los reintentos se agotaron en 2 corridas seguidas. "
                + "Checkpoint guardado; reanudá más tarde con el mismo comando.");
          }
        }
      }
    } catch (StopTanda corte) {
      stop = corte.getMessage();
    } finally {
      if (fake != null) {
        fake.close();
      }
      writeReport(settings, checkpoint, stop);
    }
    if (stop != null) {
      LOG.warn(stop);
    }
  }

  /** Datos fijos de una tanda. */
  private record Context(HarnessSettings settings, String secrets, String baseUrl, HarnessFakeProvider fake) { }

  /** Corta si el tope de llamadas (medidas y de referencia) ya se alcanzó. */
  private static void requireBudget(HarnessSettings settings, HarnessCheckpoint checkpoint) throws StopTanda {
    if (checkpoint.totalCalls() >= settings.maxCalls()) {
      throw new StopTanda("Corte por tope de llamadas: " + checkpoint.totalCalls() + " de "
          + settings.maxCalls() + " (con las de referencia). Checkpoint guardado; reanudá con un tope "
          + "mayor o una tanda nueva.");
    }
  }

  // ---------- Corridas de referencia del set de ruido ----------

  /**
   * Antes de medir una variante, para cada set hace K corridas de referencia con el mismo modelo y la
   * misma variante. Cada una queda en el checkpoint, así que al reanudar no se recalculan. Esas
   * corridas no entran en la medición, pero sus llamadas cuentan en el tope.
   */
  private void ensureReferences(Context ctx, HarnessCheckpoint checkpoint, Variant variant)
      throws Exception {
    HarnessSettings settings = ctx.settings();
    for (String setName : settings.sets()) {
      String refKey = referenceKey(settings, variant, setName);
      int caseCount = HarnessGoldenSets.load(setName).get("golden_cases").size();
      int rateLimited = 0;
      while (validReferences(checkpoint, refKey, caseCount) < settings.referenceRuns()) {
        List<ReferenceRecord> stored = checkpoint.referencesFor(refKey);
        if (stored.size() >= 2 * settings.referenceRuns()) {
          throw new StopTanda("No se pudieron armar las " + settings.referenceRuns()
              + " corridas de referencia de " + setName + " [" + variant.label() + "]: " + stored.size()
              + " intentos, solo " + validReferences(checkpoint, refKey, caseCount)
              + " completos. Revisá el proveedor y reanudá.");
        }
        requireBudget(settings, checkpoint);
        ReferenceRecord reference = runReference(ctx, variant, refKey, stored.size() + 1, setName);
        checkpoint.addReference(reference);
        LOG.info("Referencia {} de {} [{} · {}]: {} ({} llamadas)", stored.size() + 1,
            settings.referenceRuns(), variant.label(), setName,
            reference.cases().size() == caseCount ? "completa" : "incompleta", reference.calls());
        rateLimited = reference.cases().isEmpty() ? rateLimited + 1 : 0;
        if (rateLimited >= 2) {
          throw new StopTanda("Corte por referencias incompletas seguidas en " + setName
              + " (probable 429 sostenido). Checkpoint guardado; reanudá más tarde.");
        }
      }
    }
  }

  private static int validReferences(HarnessCheckpoint checkpoint, String refKey, int caseCount) {
    return (int) checkpoint.referencesFor(refKey).stream().filter(r -> r.cases().size() == caseCount).count();
  }

  private ReferenceRecord runReference(Context ctx, Variant variant, String refKey, int index, String setName) {
    Instant start = Instant.now();
    List<Map<String, Integer>> cases = List.of();
    try {
      ObjectNode bundle = HarnessGoldenSets.bundle(HarnessGoldenSets.load(setName), variant.skills(), null);
      Launched launched = launch(ctx, bundle);
      JsonNode run = awaitTerminal(launched);
      cases = caseScores(launched.runId());
      LOG.info("Referencia {} [{}]: corrida {}", index, setName, run.path("state").asText());
    } catch (Exception failure) {
      LOG.error("Corrida de referencia {} falló por excepción", refKey, failure);
    }
    CallStats stats = callsSince(ctx.settings().model(), start);
    return new ReferenceRecord(refKey, index, stats.calls(), stats.tokens(), cases, Instant.now().toString());
  }

  /** Notas del modelo por caso de una corrida, en el orden del set; vacío si no están todas. */
  private List<Map<String, Integer>> caseScores(String runId) throws IOException {
    List<String> rows = jdbc.query(
        "select r.model_scores::text from llm.calibration_case_results r"
            + " join llm.golden_set_cases c on c.id = r.golden_set_case_id"
            + " where r.calibration_run_id = ?::uuid order by c.case_order",
        (rs, rowNum) -> rs.getString(1), runId);
    List<Map<String, Integer>> scores = new ArrayList<>();
    for (String row : rows) {
      scores.add(json.readValue(row, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Integer>>() { }));
    }
    return scores;
  }

  private static List<List<Map<String, Integer>>> referencesByCase(
      HarnessCheckpoint checkpoint, String refKey, int caseCount) {
    List<List<Map<String, Integer>>> runs = checkpoint.referencesFor(refKey).stream()
        .filter(r -> r.cases().size() == caseCount).map(ReferenceRecord::cases).toList();
    return HarnessGoldenSets.byCase(runs, caseCount);
  }

  // ---------- Una corrida medida ----------

  private RunRecord runOnce(Context ctx, HarnessCheckpoint checkpoint, Variant variant, String key,
      int index, String setName) {
    HarnessSettings settings = ctx.settings();
    HarnessFakeProvider fake = ctx.fake();
    Instant start = Instant.now();
    long startNanos = System.nanoTime();
    int mark = fake == null ? 0 : fake.finishReasonMark();
    boolean noise = settings.golden() == GoldenKind.NOISE;
    String category;
    String failureCode = null;
    String extract;
    String promptCheck = "";
    try {
      ObjectNode base = HarnessGoldenSets.load(setName);
      List<List<Map<String, Integer>>> references = noise
          ? referencesByCase(checkpoint, referenceKey(settings, variant, setName),
              base.get("golden_cases").size())
          : null;
      Launched launched = launch(ctx, HarnessGoldenSets.bundle(base, variant.skills(), references));
      JsonNode run = awaitTerminal(launched);
      if (fake != null) {
        promptCheck = verifySkillsInPrompt(fake, mark, variant);
      }
      String state = run.path("state").asText();
      String code = run.hasNonNull("failure_code") ? run.get("failure_code").asText() : null;
      String verdict = "mae=" + run.path("mae_final").asText("?")
          + " max=" + run.path("max_individual_error").asText("?");
      if ("PASSED".equals(state)) {
        category = "PASSED";
        extract = verdict;
      } else if ("FAILED".equals(state) && VERDICT_CODE.equals(code)) {
        category = "FAILED_VERDICT";
        extract = truncate(run.path("failure_detail").asText(verdict));
      } else if ("FAILED".equals(state)) {
        category = "FAILED_TECHNICAL";
        failureCode = code == null ? "SIN_CODIGO" : code;
        extract = truncate(run.path("failure_detail").asText(failureCode));
      } else {
        category = "FAILED_TECHNICAL";
        failureCode = "HARNESS_WAIT_TIMEOUT";
        extract = "la corrida quedó en estado " + state + " tras el tiempo de espera";
      }
    } catch (Exception failure) {
      // Un error del propio arnés no es falla del sistema: se registra aparte y no entra en las tasas.
      category = "HARNESS_ERROR";
      failureCode = failure.getClass().getSimpleName();
      extract = "excepción del arnés (" + failureCode + "): " + truncate(String.valueOf(failure.getMessage()));
      LOG.error("Corrida del arnés {} falló por excepción", key, failure);
    }
    long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
    CallStats stats = callsSince(settings.model(), start);
    String finishReason = fake != null ? fake.finishReasonsSince(mark) : stats.outcomes();
    return new RunRecord(key, index, category, failureCode, durationMs, stats.calls(), stats.tokens(),
        finishReason, extract, noise, Instant.now().toString(), setName, promptCheck);
  }

  /**
   * Con el proveedor falso comprueba que el prompt recibido contiene la skill del arnés si y solo si
   * la variante es skills=si. Así la variante no es solo una etiqueta.
   */
  private static String verifySkillsInPrompt(HarnessFakeProvider fake, int mark, Variant variant) {
    int[] counts = fake.skillPromptsSince(mark);
    String check = "skills " + counts[0] + "/" + counts[1];
    if (counts[1] > 0 && variant.skills() && counts[0] != counts[1]) {
      throw new IllegalStateException("variante skills=si pero solo " + check + " pedidos llevaron la skill");
    }
    if (!variant.skills() && counts[0] != 0) {
      throw new IllegalStateException("variante skills=no pero " + check + " pedidos llevaron la skill");
    }
    return check;
  }

  /** Prepara el evaluador y lanza una corrida desde el borrador que crea el bundle. */
  private Launched launch(Context ctx, ObjectNode bundle) throws Exception {
    releaseEvaluatorLeftovers();
    seedEvaluatorBudgetPolicy();
    drainCalibrationQueue();
    activateEvaluator(ctx.settings().model(), ctx.baseUrl(), ctx.secrets(), ctx.fake() != null);
    UUID course = UUID.randomUUID();
    ownCourse(course);
    String base = "/api/llm/courses/" + course;
    String draftId = body(mvc.perform(asHumanTeacher(post(base + "/calibration-bundles"), course)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .header("X-Request-Id", "harness-" + UUID.randomUUID())
            .content(json.writeValueAsString(bundle)))
        .andExpect(status().isCreated())).path("draft_id").asText();
    String runId = body(mvc.perform(asHumanTeacher(post(base + "/calibration-drafts/" + draftId + "/runs"), course)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .header("X-Request-Id", "harness-run-" + UUID.randomUUID()))
        .andExpect(status().isAccepted())).path("id").asText();
    Launched launched = new Launched(course, draftId, runId);
    dispatchStabilityGroup();
    return launched;
  }

  /** Llamadas de calibración del modelo desde {@code start}. Están en {@code llm.ai_call_log}, no en el
   * usage log en memoria del gateway, que no ve el camino de calibración. */
  private CallStats callsSince(String modelId, Instant start) {
    return jdbc.queryForObject(
        "select count(*), coalesce(sum(input_tokens + output_tokens), 0),"
            + " coalesce(string_agg(distinct outcome, ','), '') from llm.ai_call_log"
            + " where model = ? and occurred_at >= ?",
        (rs, rowNum) -> new CallStats(rs.getLong(1), rs.getLong(2), rs.getString(3)),
        modelId, Timestamp.from(start));
  }

  /** Conteo de llamadas de una corrida. */
  private record CallStats(long calls, long tokens, String outcomes) { }

  // ---------- Camino de calibración ----------

  private JsonNode run(Launched setup, String runId) throws Exception {
    return body(mvc.perform(
            asHumanTeacher(get("/api/llm/courses/" + setup.course() + "/calibrations/" + runId), setup.course()))
        .andExpect(status().isOk()));
  }

  private JsonNode awaitTerminal(Launched setup) throws Exception {
    String runId = setup.runId();
    long deadline = System.nanoTime() + RUN_TIMEOUT.toNanos();
    JsonNode run = run(setup, runId);
    while (!isTerminal(run.path("state").asText()) && System.nanoTime() < deadline) {
      Thread.sleep(2_000);
      run = run(setup, runId);
    }
    return run;
  }

  private static boolean isTerminal(String state) {
    return "PASSED".equals(state) || "FAILED".equals(state) || "CANCELLED".equals(state);
  }

  /** Cada enqueue crea un grupo de estabilidad de tres corridas (PAR-14): hay que procesarlas todas. */
  private void dispatchStabilityGroup() {
    for (int i = 0; i < 3; i++) {
      worker.dispatch();
    }
  }

  /** La cola es global: se vacía lo que dejaron otros ITs para reclamar solo las propias. */
  private void drainCalibrationQueue() {
    while (true) {
      var claimed = calibrationRuns.claimNextQueued();
      if (claimed.isEmpty()) {
        return;
      }
      calibrationRuns.fail(claimed.orElseThrow().id(), "TEST_DRAINED", "Fila residual del arnés");
    }
  }

  private void seedEvaluatorBudgetPolicy() {
    jdbc.update("delete from llm.gateway_budget_policies where function_key = 'EVALUATOR'");
    jdbc.update(
        "insert into llm.gateway_budget_policies "
            + "(organization_id, policy_id, function_key, period_kind, max_calls, max_tokens, max_cost_usd, reason) "
            + "values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'EVALUATOR', 'UTC_DAY', 100000, 100000000, 100000.0, 'WS-J harness')",
        UUID.randomUUID());
  }

  /** El evaluador y el objetivo de calibración son únicos: libera los que dejaron corridas previas. */
  private void releaseEvaluatorLeftovers() {
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE', calibration_target=false"
        + " where evaluator_state='ACTIVE' or calibration_target");
  }

  /**
   * Registra y activa el despliegue del evaluador. Con el proveedor real la credencial lleva la key
   * cifrada y el header de sesión de OpenCode Go; el valor de la key nunca se imprime.
   */
  private void activateEvaluator(String modelId, String baseUrl, String secrets, boolean fake) {
    Map<String, String> configuration = new LinkedHashMap<>();
    configuration.put("baseUrl", baseUrl);
    if (!fake) {
      configuration.put("sessionHeader", OPENCODE_SESSION_HEADER);
    }
    var credential = credentials.create(
        new ProviderCredentialRepository.NewCredential(
            "openai-compatible",
            "harness-" + modelId + "-" + UUID.randomUUID(),
            configuration,
            crypto.encrypt(secrets),
            fake ? "sk-harness-fake" : "opencode-go"),
        TEACHER);
    // Sin provider_fingerprint: el ejecutor de calibración no puede verificarlo contra el proveedor.
    var model = new ModelDescriptor(modelId, modelId, "test", CALIBRATION_CAPABILITIES,
        Map.of("runtime", "local-openai-compatible"));
    var deployment = credentials.createCandidate(credential.id(), model, 3);
    credentials.markChatVerified(deployment.id());
    credentials.activate(deployment.id());
    // Lanzar desde el borrador exige un objetivo de calibración con límites certificados.
    jdbc.update("update llm.model_deployments set calibration_target = true,"
            + " capabilities = capabilities || cast(? as jsonb) where id = ?",
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}",
        deployment.id());
  }

  // ---------- Tanda, checkpoint y reporte ----------

  private static String keyOf(HarnessSettings settings, Variant variant) {
    return prefixOf(settings) + variant.label();
  }

  private static String referenceKey(HarnessSettings settings, Variant variant, String setName) {
    return settings.provider() + "#" + settings.model() + "#" + variant.label() + "#" + setName;
  }

  private static String prefixOf(HarnessSettings settings) {
    return settings.provider() + "#" + settings.model() + "#" + settings.golden() + "#";
  }

  private void writeReport(HarnessSettings settings, HarnessCheckpoint checkpoint, String stop)
      throws IOException {
    String prefix = prefixOf(settings);
    Map<String, List<RunRecord>> byKey = checkpoint.runs().stream()
        .filter(record -> record.key().startsWith(prefix) && record.countable())
        .collect(Collectors.groupingBy(RunRecord::key, LinkedHashMap::new, Collectors.toList()));
    List<HarnessReportWriter.VariantResult> variants = new ArrayList<>();
    byKey.forEach((key, records) -> variants.add(variantResult(key.substring(prefix.length()), records)));

    LocalDate today = LocalDate.now();
    String title = "Medición del arnés de calibración, " + today;
    StringBuilder header = new StringBuilder();
    if (settings.provider() == Provider.FAKE) {
      header.append("> PRUEBA CON PROVEEDOR FALSO: valida el cableado, el conteo y el checkpoint. "
          + "No es una medición de la meta.\n\n");
    }
    header.append("Modelo: ").append(settings.model()).append(" · proveedor: ")
        .append(settings.provider()).append(" · golden: ").append(settings.golden())
        .append(" · sets: ").append(String.join(", ", settings.sets())).append("\n\n");
    long referenceRuns = checkpoint.references().stream()
        .filter(r -> r.key().startsWith(settings.provider() + "#" + settings.model() + "#")).count();
    long referenceCalls = checkpoint.references().stream()
        .filter(r -> r.key().startsWith(settings.provider() + "#" + settings.model() + "#"))
        .mapToLong(ReferenceRecord::calls).sum();
    header.append("Corridas de referencia (no medidas): ").append(referenceRuns).append(" con ")
        .append(referenceCalls).append(" llamadas. Llamadas totales del checkpoint (con referencias): ")
        .append(checkpoint.totalCalls()).append(" de un tope de ").append(settings.maxCalls())
        .append(".\n\n");
    if (stop != null) {
      header.append("Tanda interrumpida. ").append(stop).append("\n\n");
    }
    String markdown = header + HarnessReportWriter.render(title, variants);
    Files.writeString(settings.reportDir().resolve("harness-medicion-" + today + ".md"), markdown);
  }

  private static HarnessReportWriter.VariantResult variantResult(String name, List<RunRecord> records) {
    Map<String, Integer> causes = new LinkedHashMap<>();
    int falseNegatives = 0;
    for (RunRecord record : records) {
      if ("FAILED_TECHNICAL".equals(record.category())) {
        causes.merge(record.failureCode(), 1, Integer::sum);
      }
      if (record.falseNegative()) {
        falseNegatives++;
      }
    }
    List<Duration> durations = records.stream().map(r -> Duration.ofMillis(r.durationMs())).toList();
    long calls = records.stream().mapToLong(RunRecord::calls).sum();
    long tokens = records.stream().mapToLong(RunRecord::tokens).sum();
    return new HarnessReportWriter.VariantResult(name, records.size(), causes, falseNegatives,
        durations, calls, tokens);
  }

  private static String truncate(String text) {
    String clean = text == null ? "" : text.replaceAll("\\s+", " ").trim();
    return clean.length() <= 200 ? clean : clean.substring(0, 200) + "…";
  }

}
