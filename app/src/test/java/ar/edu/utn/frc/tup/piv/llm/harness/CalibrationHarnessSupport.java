package ar.edu.utn.frc.tup.piv.llm.harness;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.EvaluationTeamSettings;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.GoldenSetProposalProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricDimensionRequest;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationRunWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessCheckpoint.ReferenceRecord;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessCheckpoint.RunRecord;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessGenerated.Generated;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessGenerated.Measured;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessGenerated.SetOutcome;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.GoldenKind;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.Provider;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.Variant;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessTeamEvidence.CaseDecision;
import ar.edu.utn.frc.tup.piv.llm.it.AbstractIntegrationIT;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Lógica del arnés de medición de la meta de calibración (WS-J): corre tandas de calibraciones de punta a
 * punta por el camino real (API, cola, {@code CalibrationRunWorker}, {@code RealCalibrationExecutor})
 * y registra el resultado de cada corrida en un checkpoint reanudable.
 *
 * <p>La usan {@link CalibrationHarnessRunner}, el IT gateado de las tandas reales y fakes, y
 * {@code HarnessTeamFakeIT}, la prueba con el proveedor falso del equipo completo (A, B y árbitro).
 * Con {@code harness.team=si} da de alta B y el árbitro como los asigna un admin y reporta por corrida los
 * casos con acuerdo, los que resolvió el árbitro y los que quedaron en duda.
 *
 * <p>Con {@code harness.provider=real} usa la variable de entorno {@code OPENCODE_API_KEY} y gasta
 * cuota real: no correrlo sin una tanda aprobada.
 */
abstract class CalibrationHarnessSupport extends AbstractIntegrationIT {

  private static final Logger LOG = LoggerFactory.getLogger(CalibrationHarnessSupport.class);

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
  @Autowired AuthoringJobRunner authoringRunner;
  @Autowired EvaluatorAuthoringService authoringService;
  @Autowired GoldenSetProposalProperties proposalProperties;
  @Autowired CalibrationRepetitionProperties calibrationProperties;
  @Autowired EvaluationTeamSettings evaluationTeamSettings;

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

  /**
   * Las opciones del generador que se escriben en {@code harness.variant} (por ejemplo
   * {@code rehearsal=3,targets=levels}) llegan al servicio como propiedades; las pasadas por
   * {@code -Dllm.golden-set-proposal.*} llegan solas.
   */
  @DynamicPropertySource
  static void generatorOptions(DynamicPropertyRegistry registry) {
    String raw = System.getProperty("harness.variant", "all");
    HarnessSettings.GeneratorOptions options = HarnessSettings.GeneratorOptions.fromSystemProperties(raw);
    registry.add(HarnessSettings.GeneratorOptions.REHEARSAL_PROPERTY,
        () -> Integer.toString(options.rehearsalRepetitions()));
    registry.add(HarnessSettings.GeneratorOptions.MODE_PROPERTY, () -> options.targetMode().name());
  }

  @BeforeEach
  void permitirCalibracion() {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  /**
   * Corre la tanda completa: arma el proveedor, mide cada variante hasta completar o cortar, y escribe el reporte.
   *
   * @param settings parámetros de la tanda
   * @throws Exception si el arnés falla; un corte ordenado (tope, 429) no es una falla: queda en el reporte
   */
  void runTanda(HarnessSettings settings) throws Exception {
    if (settings.golden() == GoldenKind.GENERATED) {
      requireEffectiveGeneratorOptions(settings);
    }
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
      fake = new HarnessFakeProvider(settings.seed(), settings.fake(), settings.team());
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
      if (settings.golden() == GoldenKind.GENERATED) {
        runGenerated(ctx, checkpoint);
      } else {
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
      }
    } catch (StopTanda corte) {
      stop = corte.getMessage();
    } finally {
      if (fake != null) {
        fake.close();
      }
      // B y el árbitro apuntan al proveedor de esta tanda: si quedaran asignados, cualquier evaluación posterior
      // sobre la misma base los llamaría (con el proveedor falso, a un servidor ya cerrado).
      clearTeam();
      writeReport(settings, checkpoint, stop);
    }
    if (stop != null) {
      LOG.warn(stop);
    } else if (settings.golden() == GoldenKind.GENERATED && settings.provider() == Provider.FAKE) {
      verifyFakeGenerated(settings, checkpoint);
    }
    if (stop == null && settings.provider() == Provider.FAKE && settings.team().enabled()) {
      verifyFakeTeam(settings, checkpoint);
    }
  }

  /** El servicio tiene que estar corriendo con las opciones del generador que dice la tanda: si una
   * variable de entorno o un perfil las cambiara, la medición y su clave del checkpoint mentirían. */
  private void requireEffectiveGeneratorOptions(HarnessSettings settings) {
    var wanted = settings.generator();
    if (proposalProperties.rehearsalRepetitions() != wanted.rehearsalRepetitions()
        || proposalProperties.targetMode() != wanted.targetMode()) {
      throw new IllegalStateException("El servicio corre con rehearsal-repetitions="
          + proposalProperties.rehearsalRepetitions() + " y target-mode=" + proposalProperties.targetMode()
          + ", pero la tanda pide " + wanted.label());
    }
  }

  /** Datos fijos de una tanda. */
  private record Context(HarnessSettings settings, String secrets, String baseUrl, HarnessFakeProvider fake) { }

  /** Corta si el tope de llamadas (medidas y de referencia) ya se alcanzó. */
  private static void requireBudget(HarnessSettings settings, HarnessCheckpoint checkpoint) throws StopTanda {
    requireBudget(settings, checkpoint, 0);
  }

  /**
   * Corta si el tope ya se alcanzó o si el paso que sigue no entra en lo que queda.
   *
   * @param needed llamadas que reserva el paso que sigue: con {@code golden=generated} es su peor caso
   *     (regeneraciones, ensayos y margen para 429); con las otras tandas, su mínimo
   */
  private static void requireBudget(HarnessSettings settings, HarnessCheckpoint checkpoint, long needed)
      throws StopTanda {
    if (!HarnessBudget.fits(checkpoint.totalCalls(), needed, settings.maxCalls())) {
      throw new StopTanda("Corte por tope de llamadas: " + checkpoint.totalCalls() + " de "
          + settings.maxCalls() + " (con las de referencia" + (needed > 0 ? "; el paso que sigue reserva "
          + needed : "") + "). Checkpoint guardado; reanudá con un tope mayor o una tanda nueva.");
    }
  }

  /** Peor caso de un set con las opciones vigentes del servicio (regeneraciones y repeticiones de calibración). */
  private HarnessBudget budgetOf() {
    return new HarnessBudget(HarnessGenerated.CASES_PER_SET, proposalProperties.maxRegenerations(),
        proposalProperties.rehearsalRepetitions(), calibrationProperties.repetitions());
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
    CallStats stats = callsSince(ctx.settings().models(), start);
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
    String runId = null;
    try {
      ObjectNode base = HarnessGoldenSets.load(setName);
      List<List<Map<String, Integer>>> references = noise
          ? referencesByCase(checkpoint, referenceKey(settings, variant, setName),
              base.get("golden_cases").size())
          : null;
      Launched launched = launch(ctx, HarnessGoldenSets.bundle(base, variant.skills(), references));
      runId = launched.runId();
      JsonNode run = awaitTerminal(launched);
      if (fake != null) {
        promptCheck = verifySkillsInPrompt(fake, mark, variant);
      }
      Outcome outcome = outcomeOf(run);
      category = outcome.category();
      failureCode = outcome.failureCode();
      extract = outcome.extract();
    } catch (Exception failure) {
      // Un error del propio arnés no es falla del sistema: se registra aparte y no entra en las tasas.
      category = "HARNESS_ERROR";
      failureCode = failure.getClass().getSimpleName();
      extract = "excepción del arnés (" + failureCode + "): " + truncate(String.valueOf(failure.getMessage()));
      LOG.error("Corrida del arnés {} falló por excepción", key, failure);
    }
    long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
    CallStats stats = callsSince(settings.models(), start);
    String finishReason = fake != null ? fake.finishReasonsSince(mark) : stats.outcomes();
    HarnessTeamStats team = recordTeamCases(settings, key, index, setName, runId, start);
    return new RunRecord(key, index, category, failureCode, durationMs, stats.calls(), stats.tokens(),
        finishReason, extract, noise, Instant.now().toString(), setName, promptCheck, team);
  }

  /** Categoría de una corrida terminada, con su código de falla técnica y un extracto. */
  private record Outcome(String category, String failureCode, String extract) { }

  private static Outcome outcomeOf(JsonNode run) {
    String state = run.path("state").asText();
    String code = run.hasNonNull("failure_code") ? run.get("failure_code").asText() : null;
    String verdict = "mae=" + run.path("mae_final").asText("?")
        + " max=" + run.path("max_individual_error").asText("?");
    if ("PASSED".equals(state)) {
      return new Outcome("PASSED", null, verdict);
    }
    if ("FAILED".equals(state) && VERDICT_CODE.equals(code)) {
      return new Outcome("FAILED_VERDICT", null, truncate(run.path("failure_detail").asText(verdict)));
    }
    if ("FAILED".equals(state)) {
      String failure = code == null ? "SIN_CODIGO" : code;
      return new Outcome("FAILED_TECHNICAL", failure, truncate(run.path("failure_detail").asText(failure)));
    }
    return new Outcome("FAILED_TECHNICAL", "HARNESS_WAIT_TIMEOUT",
        "la corrida quedó en estado " + state + " tras el tiempo de espera");
  }

  // ---------- Casos generados (golden=generated) ----------

  /** Propuestas pedidas como máximo por set hasta obtener una completa. */
  private static final int MAX_PROPOSAL_ATTEMPTS = 3;

  /**
   * Para cada variante y cada set: genera los casos con la propuesta asistida (una sola vez, el
   * checkpoint lo recuerda), los confirma tal cual con referencia = objetivo, calibra y guarda las
   * medianas del evaluador. El set {@code i} usa la rúbrica del set {@code (i-1) mod N} de la lista.
   */
  private void runGenerated(Context ctx, HarnessCheckpoint checkpoint) throws Exception {
    HarnessSettings settings = ctx.settings();
    for (Variant variant : settings.variants()) {
      String key = keyOf(settings, variant);
      for (int index = 1; index <= settings.generatedSets(); index++) {
        if (checkpoint.isMeasured(key, index)) {
          continue;
        }
        HarnessBudget budget = budgetOf();
        requireBudget(settings, checkpoint, checkpoint.generatedFor(generationKey(settings), index).isPresent()
            ? budget.calibrationReserve() : budget.setReserve());
        String setName = settings.sets().get((index - 1) % settings.sets().size());
        ObjectNode set = HarnessGoldenSets.load(setName);
        Generated generated = ensureGenerated(ctx, checkpoint, index, setName, set);
        requireBudget(settings, checkpoint, budget.calibrationReserve());
        RunRecord record = measureGenerated(ctx, checkpoint, variant, key, generated, set);
        LOG.info("Set generado {} de {} [{} · {}]: {} ({} llamadas de calibración, {} ms) {}", index,
            settings.generatedSets(), variant.label(), setName, record.category(), record.calls(),
            record.durationMs(), record.promptCheck());
        if (checkpoint.trailingRateLimits() >= 2) {
          throw new StopTanda("Corte por 429 sostenido: los reintentos se agotaron en 2 corridas seguidas. "
              + "Checkpoint guardado; reanudá más tarde con el mismo comando.");
        }
      }
    }
  }

  private static String generationKey(HarnessSettings settings) {
    return settings.provider() + "#" + settings.model() + generatorTag(settings);
  }

  /** Devuelve el set ya generado o lo pide a la propuesta asistida y lo guarda. */
  private Generated ensureGenerated(Context ctx, HarnessCheckpoint checkpoint, int index, String setName,
      ObjectNode set) throws Exception {
    HarnessSettings settings = ctx.settings();
    String key = generationKey(settings);
    var stored = checkpoint.generatedFor(key, index);
    if (stored.isPresent()) {
      return stored.get();
    }
    Instant start = Instant.now();
    List<HarnessGenerated.Case> cases = List.of();
    String proposalId = "";
    int attempts = 0;
    boolean budgetCut = false;
    while (cases.isEmpty() && attempts < MAX_PROPOSAL_ATTEMPTS) {
      if (attempts > 0 && !HarnessBudget.fits(checkpoint.totalCalls() + callsSince(settings.model(), start).calls(),
          budgetOf().setReserve(), settings.maxCalls())) {
        // Otra propuesta repetiría el peor caso del set: con lo ya gastado, el tope no lo cubre.
        budgetCut = true;
        break;
      }
      attempts++;
      try {
        prepareGenerator(ctx);
        JsonNode proposal = propose(HarnessGenerated.proposalBody(set),
            Duration.ofMinutes(settings.proposalTimeoutMinutes()));
        proposalId = proposal.path("id").asText();
        if ("COMPLETED".equals(proposal.path("state").asText())
            && proposal.path("items").size() == HarnessGenerated.CASES_PER_SET) {
          cases = HarnessGenerated.casesOf(proposal, storedResult(proposalId));
        } else {
          LOG.warn("Propuesta {} [{}] terminó en {} con {} casos (intento {})", proposalId, setName,
              proposal.path("state").asText(), proposal.path("items").size(), attempts);
        }
      } catch (Exception failure) {
        LOG.error("La propuesta del set generado {} falló por excepción (intento {})", index, attempts, failure);
      }
    }
    CallStats stats = callsSince(settings.model(), start);
    long generatorCalls = generatorCallsSince(settings.model(), start);
    Generated generated = new Generated(key, index, setName, proposalId, attempts, stats.calls(),
        stats.tokens(), cases, Instant.now().toString(), generatorCalls);
    checkpoint.addGenerated(generated);
    LOG.info("Set generado {} [{}]: {} casos, {} llamadas de generación", index, setName, cases.size(),
        stats.calls());
    if (cases.isEmpty()) {
      throw new StopTanda((budgetCut ? "Corte por tope de llamadas de " + settings.maxCalls()
          + ": otra propuesta del set " + index + " no entraba. " : "")
          + "No se pudo generar el set " + index + " (" + setName + ") en " + attempts
          + " propuestas. Checkpoint guardado con las llamadas gastadas; revisá el generador y reanudá.");
    }
    return generated;
  }

  /** Evaluador y generador activos sobre el mismo despliegue, como los deja el docente al configurar. */
  private void prepareGenerator(Context ctx) {
    releaseEvaluatorLeftovers();
    seedEvaluatorBudgetPolicy();
    drainCalibrationQueue();
    UUID deployment = activateEvaluator(ctx, false);
    jdbc.update("update llm.model_deployments set state = 'ENABLED' where id = ?", deployment);
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
            + " updated_at) values (?, 'generator', ?, true, now()) on conflict (organization_id, function)"
            + " do update set model_deployment_id = excluded.model_deployment_id, enabled = true, updated_at = now()",
        TestOrganization.ID, deployment);
  }

  /**
   * Pide la propuesta al servicio del generador (el mismo caso de uso que consumen el copiloto y la cola de
   * autoría) y espera su estado terminal, procesando la cola. Es código de prueba: no hay ruta HTTP para esto.
   * Un reintento interno del trabajo (vuelve a QUEUED) no la abandona: la espera propia es mayor que
   * {@code RUN_TIMEOUT}, que sigue rigiendo las corridas de calibración.
   *
   * @return {@code id}, {@code state} e {@code items} con la forma que lee {@link HarnessGenerated#casesOf}
   */
  private JsonNode propose(ObjectNode requestBody, Duration timeout) throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    List<RubricDimensionSpec> dimensions = new ArrayList<>();
    for (JsonNode dimension : requestBody.get("dimensions")) {
      dimensions.add(json.treeToValue(dimension, RubricDimensionRequest.class).toDomain());
    }
    var input = new GoldenSetProposalInput(requestBody.path("teacher_prompt").asText(),
        requestBody.path("challenge_context").path("statement").asText(), null, dimensions,
        requestBody.path("count").asInt());
    var actor = new CallerIdentity("harness", TEACHER, "harness-gen-" + UUID.randomUUID(), null);
    AuthoringJob job = authoringService.submit(
        new EvaluatorAuthoringService.Submission(course, AuthoringJobKind.GOLDEN_SET_PROPOSAL, input, null), actor);
    long deadline = System.nanoTime() + timeout.toNanos();
    while (!isAuthoringTerminal(job.status().name()) && System.nanoTime() < deadline) {
      boolean ran = authoringRunner.runNext();
      job = authoringService.find(course, AuthoringJobKind.GOLDEN_SET_PROPOSAL, job.id()).orElseThrow();
      if (!ran && !isAuthoringTerminal(job.status().name())) {
        Thread.sleep(1_000);
      }
    }
    return proposalOf(job);
  }

  /** Arma la respuesta de la propuesta a partir del trabajo; sin casos hasta que termina con resultado. */
  private JsonNode proposalOf(AuthoringJob job) throws IOException {
    ObjectNode proposal = json.createObjectNode().put("id", job.id().toString()).put("state", job.status().name());
    ArrayNode items = proposal.putArray("items");
    if (job.payload().result() != null) {
      GoldenSetProposalResult result = json.readValue(job.payload().result(), GoldenSetProposalResult.class);
      for (ProposedGoldenCase proposed : result.cases()) {
        ObjectNode item = items.addObject();
        ArrayNode transcript = item.putArray("transcript");
        for (int position = 0; position < proposed.transcript().size(); position++) {
          var turn = proposed.transcript().get(position);
          transcript.addObject().put("role", turn.role()).put("content", turn.content()).put("position", position);
        }
        ObjectNode suggestion = item.putObject("suggestion");
        suggestion.put("target_level", proposed.targetLevel());
        suggestion.set("reference_scores", json.valueToTree(proposed.referenceScores()));
        suggestion.set("score_justifications", json.valueToTree(proposed.scoreJustifications()));
      }
    }
    return proposal;
  }

  private static boolean isAuthoringTerminal(String state) {
    return "COMPLETED".equals(state) || "FAILED".equals(state);
  }

  /** Resultado guardado del trabajo, que trae el ensayo del evaluador; la API no lo expone. */
  private JsonNode storedResult(String proposalId) throws IOException {
    List<String> rows = jdbc.query("select result::text from llm.evaluator_authoring_jobs where id = ?::uuid",
        (rs, rowNum) -> rs.getString(1), proposalId);
    return rows.isEmpty() || rows.get(0) == null ? null : json.readTree(rows.get(0));
  }

  /** Confirma los casos tal cual, calibra y guarda el set medido junto con las medianas del evaluador. */
  private RunRecord measureGenerated(Context ctx, HarnessCheckpoint checkpoint, Variant variant, String key,
      Generated generated, ObjectNode set) throws IOException {
    HarnessSettings settings = ctx.settings();
    HarnessFakeProvider fake = ctx.fake();
    Instant start = Instant.now();
    long startNanos = System.nanoTime();
    int mark = fake == null ? 0 : fake.finishReasonMark();
    String category;
    String failureCode = null;
    String extract;
    String promptCheck = "";
    List<Map<String, Integer>> medians = List.of();
    String runId = null;
    try {
      Launched launched = launch(ctx, HarnessGenerated.bundle(set, generated, variant.skills()));
      runId = launched.runId();
      JsonNode run = awaitTerminal(launched);
      if (fake != null) {
        promptCheck = verifySkillsInPrompt(fake, mark, variant);
      }
      Outcome outcome = outcomeOf(run);
      category = outcome.category();
      failureCode = outcome.failureCode();
      extract = outcome.extract();
      List<Map<String, Integer>> scores = caseScores(launched.runId());
      medians = scores.size() == generated.cases().size() ? scores : List.of();
    } catch (Exception failure) {
      category = "HARNESS_ERROR";
      failureCode = failure.getClass().getSimpleName();
      extract = "excepción del arnés (" + failureCode + "): " + truncate(String.valueOf(failure.getMessage()));
      LOG.error("Calibración del set generado {} falló por excepción", generated.index(), failure);
    }
    long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
    CallStats stats = callsSince(settings.models(), start);
    String finishReason = fake != null ? fake.finishReasonsSince(mark) : stats.outcomes();
    HarnessTeamStats team = recordTeamCases(settings, key, generated.index(), generated.setName(), runId, start);
    RunRecord record = new RunRecord(key, generated.index(), category, failureCode, durationMs, stats.calls(),
        stats.tokens(), finishReason, extract, false, Instant.now().toString(), generated.setName(), promptCheck,
        team);
    checkpoint.add(record);
    checkpoint.addMeasured(new Measured(key, generated.index(), generated.setName(), category, extract, medians,
        Instant.now().toString()));
    return record;
  }

  /**
   * Con el proveedor falso comprueba que el prompt recibido contiene la skill del arnés si y solo si
   * la variante es skills=si. Así la variante no es solo una etiqueta.
   */
  private static String verifySkillsInPrompt(HarnessFakeProvider fake, int mark, Variant variant) {
    int[] counts = fake.skillPromptsSince(mark);
    String check = "skills " + counts[0] + "/" + counts[1];
    // La medición del efecto del paquete docente agrega, por caso, una pasada sin paquete (sin skill) a propósito:
    // a lo sumo una por cada pasada completa, así que la mitad o más de los pedidos tiene que llevarla.
    if (counts[1] > 0 && variant.skills() && (counts[0] == 0 || counts[0] < counts[1] - counts[0])) {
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
    activateEvaluator(ctx, true);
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
    return callsSince(List.of(modelId), start);
  }

  /** Llamadas de calibración de todos los modelos dados (A y, con equipo, B y el árbitro) desde {@code start}. */
  private CallStats callsSince(List<String> models, Instant start) {
    String placeholders = models.stream().map(model -> "?").collect(Collectors.joining(", "));
    List<Object> args = new ArrayList<>(models);
    args.add(Timestamp.from(start));
    return jdbc.queryForObject(
        "select count(*), coalesce(sum(input_tokens + output_tokens), 0),"
            + " coalesce(string_agg(distinct outcome, ','), '') from llm.ai_call_log"
            + " where model in (" + placeholders + ") and occurred_at >= ?",
        (rs, rowNum) -> new CallStats(rs.getLong(1), rs.getLong(2), rs.getString(3)),
        args.toArray());
  }

  /** Llamadas de la función GENERATOR del modelo desde {@code start}: las del generador de casos; el resto
   * de las de la generación son del ensayo del evaluador. */
  private long generatorCallsSince(String modelId, Instant start) {
    Long calls = jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where model = ? and occurred_at >= ? and upper(function_key) = 'GENERATOR'",
        Long.class, modelId, Timestamp.from(start));
    return calls == null ? 0 : calls;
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
    jdbc.update("delete from llm.gateway_budget_policies where function_key in ('EVALUATOR', 'GENERATOR')");
    for (String function : List.of("EVALUATOR", "GENERATOR")) {
      jdbc.update(
          "insert into llm.gateway_budget_policies "
              + "(organization_id, policy_id, function_key, period_kind, max_calls, max_tokens, max_cost_usd, reason) "
              + "values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, ?, 'UTC_DAY', 100000, 100000000, 100000.0, "
              + "'WS-J harness')",
          UUID.randomUUID(), function);
    }
  }

  /** El evaluador y el objetivo de calibración son únicos: libera los que dejaron corridas previas. */
  private void releaseEvaluatorLeftovers() {
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE', calibration_target=false"
        + " where evaluator_state='ACTIVE' or calibration_target");
  }

  /** Slot de candidato de A: el que siempre usó el arnés. */
  private static final int SLOT_A = 3;
  /** Slot de candidato de B: distinto del de A y del árbitro, para que ninguno archive a otro. */
  private static final int SLOT_B = 1;
  /** Slot de candidato del árbitro. */
  private static final int SLOT_ARBITER = 2;

  /**
   * Registra y activa el despliegue del evaluador A y, con equipo y {@code withTeam}, da de alta B y el árbitro
   * con la misma credencial y la misma base URL, y los asigna a sus funciones. Sin equipo (o sin {@code withTeam})
   * quita cualquier asignación de B y del árbitro que haya dejado una tanda anterior, para que la calibración
   * corra con A solo. Con el proveedor real la credencial lleva la key cifrada y el header de sesión de OpenCode
   * Go; el valor de la key nunca se imprime.
   */
  private UUID activateEvaluator(Context ctx, boolean withTeam) {
    HarnessSettings settings = ctx.settings();
    boolean fake = ctx.fake() != null;
    Map<String, String> configuration = new LinkedHashMap<>();
    configuration.put("baseUrl", ctx.baseUrl());
    if (!fake) {
      configuration.put("sessionHeader", OPENCODE_SESSION_HEADER);
    }
    var credential = credentials.create(
        new ProviderCredentialRepository.NewCredential(
            "openai-compatible",
            "harness-" + settings.modelLabel() + "-" + UUID.randomUUID(),
            configuration,
            crypto.encrypt(ctx.secrets()),
            fake ? "sk-harness-fake" : "opencode-go"),
        TEACHER);
    // Sin provider_fingerprint: el ejecutor de calibración no puede verificarlo contra el proveedor.
    var deployment = credentials.createCandidate(credential.id(), descriptorOf(settings.model()), SLOT_A);
    credentials.markChatVerified(deployment.id());
    credentials.activate(deployment.id());
    // Lanzar desde el borrador exige un objetivo de calibración con límites certificados.
    jdbc.update("update llm.model_deployments set calibration_target = true,"
            + " capabilities = capabilities || cast(? as jsonb) where id = ?",
        CERTIFIED_LIMITS, deployment.id());
    clearTeam();
    if (withTeam && settings.team().enabled()) {
      assignMember(credential.id(), "evaluator_b", settings.team().modelB(), SLOT_B);
      assignMember(credential.id(), "evaluator_arbiter", settings.team().modelArbiter(), SLOT_ARBITER);
    }
    return deployment.id();
  }

  /** Límites de contexto certificados con el snapshot, igual que para A. */
  private static final String CERTIFIED_LIMITS =
      "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
          + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
          + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}";

  private static ModelDescriptor descriptorOf(String modelId) {
    return new ModelDescriptor(modelId, modelId, "test", CALIBRATION_CAPABILITIES,
        Map.of("runtime", "local-openai-compatible"));
  }

  /**
   * Da de alta el despliegue de un miembro del equipo y lo asigna a su función como lo hace un admin: una fila de
   * {@code function_model_config} habilitada que apunta al despliegue. No se activa como evaluador: el evaluador
   * activo y el objetivo de calibración son únicos y son los de A.
   */
  private void assignMember(UUID credentialId, String function, String modelId, int slot) {
    var member = credentials.createCandidate(credentialId, descriptorOf(modelId), slot);
    credentials.markChatVerified(member.id());
    jdbc.update("update llm.model_deployments set state = 'ENABLED',"
            + " capabilities = capabilities || cast(? as jsonb) where id = ?", CERTIFIED_LIMITS, member.id());
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
            + " updated_at) values (?, ?, ?, true, now()) on conflict (organization_id, function)"
            + " do update set model_deployment_id = excluded.model_deployment_id, enabled = true, updated_at = now()",
        TestOrganization.ID, function, member.id());
  }

  /** Quita las asignaciones de B y del árbitro: sin ellas la calibración corre con A solo. */
  private void clearTeam() {
    jdbc.update("delete from llm.function_model_config where function in ('evaluator_b', 'evaluator_arbiter')");
  }

  // ---------- Equipo: evidencia por caso, cifras y cases-*.json ----------

  /**
   * Lee lo que el equipo decidió en cada caso de la corrida, guarda el {@code cases-*.json} y arma las cifras de la
   * corrida. Sin equipo guarda solo las notas por caso y devuelve nulo.
   */
  private HarnessTeamStats recordTeamCases(HarnessSettings settings, String key, int index, String setName,
      String runId, Instant start) {
    if (runId == null) {
      return null;
    }
    try {
      List<CaseRow> rows = caseRows(runId);
      List<CaseDecision> decisions = new ArrayList<>();
      for (int i = 0; i < rows.size(); i++) {
        decisions.add(HarnessTeamEvidence.parse(i + 1, rows.get(i).team()));
      }
      writeCases(settings, key, index, setName, rows, decisions);
      if (!settings.team().enabled()) {
        return null;
      }
      return HarnessTeamStats.of(decisions, callsOf(settings.model(), start), callsOf(settings.team().modelB(), start),
          callsOf(settings.team().modelArbiter(), start), effectOf(runId));
    } catch (IOException | RuntimeException failure) {
      // Un fallo al leer la evidencia no invalida la corrida: queda dicho y la corrida sigue sin cifras de equipo.
      LOG.error("No se pudo leer la evidencia del equipo de la corrida {} ({})", runId, key, failure);
      return null;
    }
  }

  /** Notas del modelo y evidencia del equipo de un caso, en el orden del set. */
  private record CaseRow(Map<String, Integer> scores, String team) { }

  private List<CaseRow> caseRows(String runId) {
    return jdbc.query(
        "select r.model_scores::text, (r.output_artifact -> 'team')::text from llm.calibration_case_results r"
            + " join llm.golden_set_cases c on c.id = r.golden_set_case_id"
            + " where r.calibration_run_id = ?::uuid order by c.case_order",
        (rs, rowNum) -> {
          try {
            return new CaseRow(rs.getString(1) == null ? Map.of()
                : json.readValue(rs.getString(1), new com.fasterxml.jackson.core.type.TypeReference<
                    Map<String, Integer>>() { }), rs.getString(2));
          } catch (IOException unreadable) {
            throw new IllegalStateException("Notas del caso ilegibles", unreadable);
          }
        }, runId);
  }

  private long callsOf(String modelId, Instant start) {
    return callsSince(modelId, start).calls();
  }

  /** Efecto del paquete docente (ACERCA, SIN_EFECTO o ALEJA) si el servicio lo midió en la corrida; nulo si no. */
  private String effectOf(String runId) {
    List<String> verdicts = jdbc.query(
        "select inference_policy #>> '{effect,verdict}' from llm.calibration_runs where id = ?::uuid",
        (rs, rowNum) -> rs.getString(1), runId);
    return verdicts.isEmpty() ? null : verdicts.get(0);
  }

  /** Guarda en {@code cases-*.json} la decisión del equipo (y las notas del modelo) de cada caso de la corrida. */
  private void writeCases(HarnessSettings settings, String key, int index, String setName, List<CaseRow> rows,
      List<CaseDecision> decisions) throws IOException {
    List<Map<String, Object>> cases = new ArrayList<>();
    for (int i = 0; i < rows.size(); i++) {
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("case", i + 1);
      entry.put("modelScores", rows.get(i).scores());
      if (settings.team().enabled()) {
        entry.put("status", decisions.get(i).status());
        entry.put("dimensions", decisions.get(i).dimensions());
      }
      cases.add(entry);
    }
    Map<String, Object> file = new LinkedHashMap<>();
    file.put("key", key);
    file.put("run", index);
    file.put("set", setName);
    file.put("team", settings.team().enabled());
    file.put("cases", cases);
    Files.createDirectories(settings.reportDir());
    Path target = settings.reportDir().resolve(
        "cases-" + LocalDate.now() + "-" + key.replaceAll("[^A-Za-z0-9._=+-]", "_") + "-" + index + ".json");
    new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(target.toFile(), file);
  }

  /**
   * Con el proveedor falso el equipo tiene que haber trabajado entero: A, B y el árbitro respondieron llamadas,
   * y cada corrida con equipo trae sus cifras. Si faltara uno, la tanda mediría otra cosa que lo que dice.
   */
  private static void verifyFakeTeam(HarnessSettings settings, HarnessCheckpoint checkpoint) {
    String prefix = prefixOf(settings);
    List<HarnessTeamStats> teams = checkpoint.runs().stream()
        .filter(record -> record.key().startsWith(prefix) && record.countable()).map(RunRecord::team).toList();
    if (teams.isEmpty() || teams.stream().anyMatch(java.util.Objects::isNull)) {
      throw new AssertionError("Con harness.team=si toda corrida debía traer las cifras del equipo");
    }
    long a = teams.stream().mapToLong(HarnessTeamStats::callsA).sum();
    long b = teams.stream().mapToLong(HarnessTeamStats::callsB).sum();
    long arbiter = teams.stream().mapToLong(HarnessTeamStats::callsArbiter).sum();
    if (a == 0 || b == 0 || arbiter == 0) {
      throw new AssertionError("El equipo debía usar las tres funciones: llamadas de A " + a + ", de B " + b
          + " y del árbitro " + arbiter);
    }
  }

  // ---------- Tanda, checkpoint y reporte ----------

  private static String keyOf(HarnessSettings settings, Variant variant) {
    return prefixOf(settings) + variant.label() + generatorTag(settings);
  }

  /** Las opciones del generador distintas de las de por defecto forman parte de la clave: así una
   * tanda con otra configuración no reanuda ni mezcla las mediciones de otra. Solo en golden=generated. */
  private static String generatorTag(HarnessSettings settings) {
    return settings.golden() == GoldenKind.GENERATED ? settings.generator().tag() : "";
  }

  private static String referenceKey(HarnessSettings settings, Variant variant, String setName) {
    return settings.provider() + "#" + settings.modelLabel() + "#" + variant.label() + "#" + setName;
  }

  private static String prefixOf(HarnessSettings settings) {
    return settings.provider() + "#" + settings.modelLabel() + "#" + settings.golden() + "#";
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
    header.append("Modelo: ").append(settings.modelLabel()).append(" · proveedor: ")
        .append(settings.provider()).append(" · golden: ").append(settings.golden())
        .append(" · sets: ").append(String.join(", ", settings.sets())).append("\n\n");
    long referenceRuns = checkpoint.references().stream()
        .filter(r -> r.key().startsWith(settings.provider() + "#" + settings.modelLabel() + "#")).count();
    long referenceCalls = checkpoint.references().stream()
        .filter(r -> r.key().startsWith(settings.provider() + "#" + settings.modelLabel() + "#"))
        .mapToLong(ReferenceRecord::calls).sum();
    header.append("Corridas de referencia (no medidas): ").append(referenceRuns).append(" con ")
        .append(referenceCalls).append(" llamadas. Llamadas totales del checkpoint (con referencias): ")
        .append(checkpoint.totalCalls()).append(" de un tope de ").append(settings.maxCalls())
        .append(".\n\n");
    if (settings.golden() == GoldenKind.GENERATED) {
      header.append(budgetNote(settings, checkpoint, stop != null));
    }
    if (stop != null) {
      header.append("Tanda interrumpida. ").append(stop).append("\n\n");
    }
    String markdown = header + HarnessReportWriter.render(title, variants);
    if (settings.team().enabled()) {
      markdown += "\n" + teamSection(settings, checkpoint, prefix);
    }
    if (settings.golden() == GoldenKind.GENERATED) {
      markdown += "\n" + generatedSection(settings, checkpoint, prefix);
    }
    Files.writeString(settings.reportDir().resolve("harness-medicion-" + today + ".md"), markdown);
  }

  /** Sección del equipo: por corrida, acuerdo A–B, árbitro, duda, llamadas por caso, efecto y duración. */
  private String teamSection(HarnessSettings settings, HarnessCheckpoint checkpoint, String prefix) {
    List<HarnessTeamReport.Row> rows = checkpoint.runs().stream()
        .filter(record -> record.key().startsWith(prefix) && record.countable() && record.team() != null)
        .map(record -> new HarnessTeamReport.Row(record.key().substring(prefix.length()), record.index(),
            record.setName(), record.durationMs(), record.team()))
        .toList();
    String models = "A = " + settings.model() + " · B = " + settings.team().modelB() + " (razonamiento "
        + effortLabel(evaluationTeamSettings.evaluatorBReasoningEffort()) + ") · árbitro = "
        + settings.team().modelArbiter() + " (razonamiento "
        + effortLabel(evaluationTeamSettings.arbiterReasoningEffort()) + "). Las llamadas se cuentan por modelo.";
    String section = HarnessTeamReport.render(models, rows);
    return section.isEmpty() ? "## Equipo de evaluación\n\n" + models + "\n\nSin corridas con equipo.\n" : section;
  }

  private static String effortLabel(String effort) {
    return effort == null ? "sin indicar" : effort;
  }

  /** Llamadas reales usadas, llamadas reservadas por set y sets medidos, para el reporte. */
  private String budgetNote(HarnessSettings settings, HarnessCheckpoint checkpoint, boolean interrupted) {
    HarnessBudget budget = budgetOf();
    String generationKey = generationKey(settings);
    long measured = settings.variants().stream()
        .mapToLong(v -> outcomesOf(checkpoint, keyOf(settings, v), generationKey).stream()
            .filter(SetOutcome::complete).count()).sum();
    long total = (long) settings.generatedSets() * settings.variants().size();
    StringBuilder note = new StringBuilder("Tope duro de llamadas: ").append(settings.maxCalls())
        .append(". Llamadas reales usadas: ").append(checkpoint.totalCalls())
        .append(". Reserva por set (no se empieza un set si no entra): ").append(budget.setReserve())
        .append(" (").append(budget.describe()).append("). Entran seguros ")
        .append(budget.safeSets(settings.maxCalls())).append(" sets aun con el peor caso en todos.\n\n");
    if (checkpoint.totalCalls() > settings.maxCalls()) {
      note.append("**ATENCIÓN: se pasó el tope** (los reintentos por 429 superaron el margen).\n\n");
    }
    if (interrupted && measured < total) {
      note.append("Se midieron ").append(measured).append(" sets de ").append(total)
          .append(": el siguiente no entraba en el tope o la tanda se cortó (ver abajo).\n\n");
    }
    return note.toString();
  }

  /** Una sección por variante con los sets generados y medidos bajo ella. */
  private static String generatedSection(HarnessSettings settings, HarnessCheckpoint checkpoint, String prefix) {
    String generationKey = generationKey(settings);
    var generationCalls = new HarnessGeneratedReport.GenerationCalls(
        checkpoint.generated().stream().filter(g -> g.key().equals(generationKey))
            .mapToLong(Generated::generatorCalls).sum(),
        checkpoint.generated().stream().filter(g -> g.key().equals(generationKey))
            .mapToLong(Generated::rehearsalCalls).sum());
    StringBuilder out = new StringBuilder();
    for (Variant variant : settings.variants()) {
      String key = keyOf(settings, variant);
      List<SetOutcome> outcomes = outcomesOf(checkpoint, key, generationKey);
      long calibrationCalls = checkpoint.runs().stream().filter(r -> r.key().equals(key))
          .mapToLong(RunRecord::calls).sum();
      out.append("### Variante ").append(variant.label()).append("\n\n")
          .append(HarnessGeneratedReport.render(outcomes, generationCalls, calibrationCalls, settings.maxCalls(),
              settings.generator().label()))
          .append('\n');
    }
    return out.toString();
  }

  private static List<SetOutcome> outcomesOf(HarnessCheckpoint checkpoint, String key, String generationKey) {
    List<SetOutcome> outcomes = new ArrayList<>();
    for (Measured measured : checkpoint.measured()) {
      if (!measured.key().equals(key)) {
        continue;
      }
      List<HarnessGenerated.Case> cases = checkpoint.generatedFor(generationKey, measured.index())
          .map(Generated::cases).orElse(List.of());
      outcomes.add(new SetOutcome(measured.setName(), HarnessGenerated.weightsOf(HarnessGoldenSets.load(measured.setName())),
          cases, measured.medians(), measured.category(), measured.verdict()));
    }
    return outcomes;
  }

  /**
   * Con el proveedor falso las cifras tienen valor conocido: el evaluador falso puntúa el objetivo más
   * {@link HarnessFakeProvider#GENERATED_BIAS} (con tope en 100) y ruido de ±{@code noise}. Si el modo
   * contara mal, esta comprobación corta la corrida.
   */
  private static void verifyFakeGenerated(HarnessSettings settings, HarnessCheckpoint checkpoint) {
    String generationKey = generationKey(settings);
    for (Variant variant : settings.variants()) {
      List<SetOutcome> complete = outcomesOf(checkpoint, keyOf(settings, variant), generationKey).stream()
          .filter(SetOutcome::complete).toList();
      if (complete.size() != settings.generatedSets()) {
        throw new AssertionError("Con el proveedor falso todos los sets debían quedar medidos: "
            + complete.size() + " de " + settings.generatedSets() + " [" + variant.label() + "]");
      }
      double expected = 0;
      int points = 0;
      verifyFakeCalls(settings, checkpoint, generationKey);
      for (SetOutcome outcome : complete) {
        if (outcome.cases().size() != HarnessGenerated.CASES_PER_SET) {
          throw new AssertionError("Cada set debía traer " + HarnessGenerated.CASES_PER_SET + " casos");
        }
        for (HarnessGenerated.Case generated : outcome.cases()) {
          for (int target : generated.target().values()) {
            if (settings.generator().targetMode() == ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetMode.LEVELS
                && target != 25 && target != 60 && target != 90) {
              throw new AssertionError("Con target-mode=LEVELS el objetivo debía ser 25, 60 o 90: " + target);
            }
            expected += HarnessFakeProvider.biasedScore(target) - target;
            points++;
          }
        }
      }
      HarnessGenerated.Summary summary = HarnessGenerated.summarize(complete);
      double tolerance = settings.fake().noise() + 1.0;
      if (summary.points() != points || Math.abs(summary.meanBias() - expected / points) > tolerance) {
        throw new AssertionError("Sesgo medio " + summary.meanBias() + " lejos del esperado " + expected / points
            + " (±" + tolerance + ") [" + variant.label() + "]");
      }
    }
  }

  /**
   * Con el proveedor falso sin fallas forzadas las llamadas tienen valor conocido: el generador hace una
   * por intento de cada caso y el ensayo, {@code rehearsal-repetitions} por intento. Si el conteo del
   * arnés no coincide, el reporte de llamadas mentiría. Con fallas forzadas solo se exige lo mínimo.
   */
  private static void verifyFakeCalls(HarnessSettings settings, HarnessCheckpoint checkpoint,
      String generationKey) {
    boolean clean = settings.fake().rateLimitPercent() == 0 && settings.fake().emptyPercent() == 0
        && settings.fake().lengthPercent() == 0;
    int repetitions = settings.generator().rehearsalRepetitions();
    for (Generated generated : checkpoint.generated()) {
      if (!generated.key().equals(generationKey) || generated.cases().isEmpty()) {
        continue;
      }
      long attempts = generated.cases().stream().mapToLong(HarnessGenerated.Case::attempts).sum();
      boolean ok = clean
          ? generated.generatorCalls() == attempts && generated.rehearsalCalls() == attempts * repetitions
          : generated.generatorCalls() >= generated.cases().size()
              && generated.rehearsalCalls() >= generated.cases().size();
      if (!ok) {
        throw new AssertionError("Conteo de llamadas del set " + generated.index() + ": generador "
            + generated.generatorCalls() + " y ensayo " + generated.rehearsalCalls() + ", con " + attempts
            + " intentos de generación y " + repetitions + " ensayos por intento");
      }
    }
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
