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
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessCheckpoint.RunRecord;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.GoldenKind;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.Provider;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.Variant;
import ar.edu.utn.frc.tup.piv.llm.it.AbstractIntegrationIT;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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

  /** Golden set del docente de los fixtures, igual que {@code GoldenSetFlowIT.CASE}. */
  static final String CASE =
      """
      {"transcript":[{"role":"STUDENT","content":"¿Cómo calculo la complejidad de una búsqueda binaria?"}],
       "challengeContext":{"statement":"Explicar complejidad logarítmica","expectedKeyPoints":["mitad","O(log n)"]},
       "author":"Docente","reference_scores":{"AUTONOMY":85,"CLARITY":90,"PROGRESSION":88,"COMPLIANCE":92,"EFFICIENCY":85},
       "score_justifications":{"AUTONOMY":"resolvió solo"}}""";

  static final List<String> DIMENSIONS =
      List.of("AUTONOMY", "CLARITY", "PROGRESSION", "COMPLIANCE", "EFFICIENCY");
  private static final int CASE_COUNT = 3;
  private static final Duration RUN_TIMEOUT = Duration.ofMinutes(10);
  private static final UUID RUBRIC_TEMPLATE =
      UUID.fromString("10000000-0000-0000-0000-000000000002");
  private static final ProviderCapabilities CALIBRATION_CAPABILITIES =
      new ProviderCapabilities(true, true, true, true, true, true, false, false, false);

  @Autowired ProviderCredentialRepository credentials;
  @Autowired CalibrationRunWorker worker;
  @Autowired CalibrationRunRepository calibrationRuns;

  /** Permiso de calibración de Cursos: no está levantado en tests, así que se resuelve como ALLOWED. */
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  /** Golden set publicado de una corrida. */
  private record Setup(UUID course, String goldenSetId, String rubricId) { }

  @BeforeEach
  void permitirCalibracion() {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  @Test
  void correrTanda() throws Exception {
    HarnessSettings settings = HarnessSettings.fromSystemProperties();
    Files.createDirectories(settings.reportDir());
    HarnessCheckpoint checkpoint = HarnessCheckpoint.load(settings.checkpoint());
    List<List<Map<String, Integer>>> priors = settings.golden() == GoldenKind.NOISE
        ? priorRunsByCase(loadPriors(settings.priors()))
        : null;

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
      secrets = "{\"apiKey\":\"sk-harness-fake\"}";
      baseUrl = fake.baseUrl();
    }

    String stop = null;
    try {
      outer:
      for (Variant variant : settings.variants()) {
        String key = keyOf(settings, variant);
        while (checkpoint.countFor(key) < settings.runs()) {
          if (checkpoint.totalCalls() >= settings.maxCalls()) {
            stop = "Corte por tope de llamadas: " + checkpoint.totalCalls() + " de " + settings.maxCalls()
                + ". Checkpoint guardado; reanudá con un tope mayor o una tanda nueva.";
            break outer;
          }
          RunRecord record = runOnce(settings, variant, key, checkpoint.countFor(key) + 1,
              secrets, baseUrl, fake, priors);
          checkpoint.add(record);
          LOG.info("Corrida {} de {} [{}]: {} ({} llamadas, {} ms)", record.index(), settings.runs(),
              variant.label(), record.category(), record.calls(), record.durationMs());
          if (checkpoint.trailingRateLimits() >= 2) {
            stop = "Corte por 429 sostenido: los reintentos se agotaron en 2 corridas seguidas. "
                + "Checkpoint guardado; reanudá más tarde con el mismo comando.";
            break outer;
          }
        }
      }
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

  private RunRecord runOnce(HarnessSettings settings, Variant variant, String key, int index,
      String secrets, String baseUrl, HarnessFakeProvider fake,
      List<List<Map<String, Integer>>> priors) {
    Instant start = Instant.now();
    long startNanos = System.nanoTime();
    int mark = fake == null ? 0 : fake.finishReasonMark();
    boolean noise = settings.golden() == GoldenKind.NOISE;
    String category;
    String failureCode = null;
    String extract;
    try {
      releaseEvaluatorLeftovers();
      seedEvaluatorBudgetPolicy();
      drainCalibrationQueue();
      activateEvaluator(settings.model(), baseUrl, secrets, fake != null);
      Setup setup = publishGoldenAndRubric(noise, priors);
      String runId = enqueue(setup);
      dispatchStabilityGroup();
      JsonNode run = awaitTerminal(setup, runId);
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
      extract = "excepción del arnés (" + failureCode + "), ver log";
      LOG.error("Corrida del arnés {} falló por excepción", key, failure);
    }
    long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
    CallStats stats = callsSince(settings.model(), start);
    String finishReason = fake != null ? fake.finishReasonsSince(mark) : stats.outcomes();
    return new RunRecord(key, index, category, failureCode, durationMs, stats.calls(), stats.tokens(),
        finishReason, extract, settings.golden() == GoldenKind.NOISE, Instant.now().toString());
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

  // ---------- Golden set y rúbrica ----------

  private Setup publishGoldenAndRubric(boolean noise, List<List<Map<String, Integer>>> priors)
      throws Exception {
    List<String> cases = noise ? noiseCases(priors) : repeated(CASE, CASE_COUNT);
    UUID course = UUID.randomUUID();
    ownCourse(course);
    String golden = "/api/llm/courses/" + course + "/golden-sets";
    String goldenSetId =
        body(mvc.perform(asHumanTeacher(post(golden), course).content("{\"name\":\"HARNESS\"}"))
                .andExpect(status().isCreated()))
            .path("id")
            .asText();
    for (String caseJson : cases) {
      mvc.perform(asHumanTeacher(post(golden + "/" + goldenSetId + "/cases"), course).content(caseJson))
          .andExpect(status().isCreated());
    }
    mvc.perform(asHumanTeacher(post(golden + "/" + goldenSetId + "/publish"), course))
        .andExpect(status().isOk());
    String rubricId =
        body(mvc.perform(
                    asHumanTeacher(post("/api/llm/courses/" + course + "/rubrics"), course)
                        .content("{\"template_version_id\":\"" + RUBRIC_TEMPLATE + "\",\"name\":\"HARNESS\"}"))
                .andExpect(status().isCreated()))
            .path("id")
            .asText();
    mvc.perform(asHumanTeacher(post("/api/llm/courses/" + course + "/rubrics/" + rubricId + "/publish"), course))
        .andExpect(status().isNoContent());
    return new Setup(course, goldenSetId, rubricId);
  }

  /**
   * Arma el set de ruido: la referencia de cada caso es la mediana de sus corridas previas, marcada
   * {@code MODEL_ACCEPTED}. Cualquier rechazo sobre este set es un falso negativo por ruido.
   */
  private List<String> noiseCases(List<List<Map<String, Integer>>> priors) throws IOException {
    ObjectNode bundle = json.createObjectNode();
    ArrayNode dimensions = bundle.putArray("dimensions");
    DIMENSIONS.forEach(dimension -> dimensions.addObject().put("key", dimension));
    ArrayNode golden = bundle.putArray("golden_cases");
    for (int i = 0; i < CASE_COUNT; i++) {
      golden.add(json.readTree(CASE));
    }
    ObjectNode built = NoiseGoldenSetBuilder.build(bundle, priors);
    List<String> cases = new ArrayList<>();
    for (JsonNode caseNode : built.get("golden_cases")) {
      cases.add(json.writeValueAsString(caseNode));
    }
    return cases;
  }

  private List<List<Map<String, Integer>>> loadPriors(Path file) throws IOException {
    if (!Files.exists(file)) {
      throw new IllegalStateException("Falta el archivo de corridas previas " + file
          + " (harness.priors). El set de ruido necesita 3 corridas previas del mismo modelo.");
    }
    List<List<Map<String, Integer>>> runs =
        json.readValue(file.toFile(), new TypeReference<List<List<Map<String, Integer>>>>() { });
    if (runs.isEmpty()) {
      throw new IllegalStateException("El archivo de corridas previas " + file + " está vacío");
    }
    return runs;
  }

  /** Transpone corridas × casos a casos × corridas, como lo pide el builder. */
  private static List<List<Map<String, Integer>>> priorRunsByCase(List<List<Map<String, Integer>>> runs) {
    List<List<Map<String, Integer>>> byCase = new ArrayList<>();
    for (int i = 0; i < CASE_COUNT; i++) {
      List<Map<String, Integer>> perRun = new ArrayList<>();
      for (List<Map<String, Integer>> run : runs) {
        perRun.add(run.get(i));
      }
      byCase.add(perRun);
    }
    return byCase;
  }

  private static List<String> repeated(String value, int times) {
    List<String> out = new ArrayList<>();
    for (int i = 0; i < times; i++) {
      out.add(value);
    }
    return out;
  }

  // ---------- Camino de calibración ----------

  private String enqueue(Setup setup) throws Exception {
    String payload = "{\"rubric_version_id\":\"" + setup.rubricId()
        + "\",\"golden_set_version_id\":\"" + setup.goldenSetId() + "\"}";
    return body(mvc.perform(
                asHumanTeacher(post("/api/llm/courses/" + setup.course() + "/calibrations"), setup.course())
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .content(payload))
            .andExpect(status().isAccepted()))
        .path("id")
        .asText();
  }

  private JsonNode run(Setup setup, String runId) throws Exception {
    return body(mvc.perform(
            asHumanTeacher(get("/api/llm/courses/" + setup.course() + "/calibrations/" + runId), setup.course()))
        .andExpect(status().isOk()));
  }

  private JsonNode awaitTerminal(Setup setup, String runId) throws Exception {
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
  }

  // ---------- Tanda, checkpoint y reporte ----------

  private static String keyOf(HarnessSettings settings, Variant variant) {
    return prefixOf(settings) + variant.label();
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
        .append(settings.provider()).append(" · golden: ").append(settings.golden()).append("\n\n");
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
