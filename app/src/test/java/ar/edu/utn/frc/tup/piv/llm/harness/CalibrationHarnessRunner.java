package ar.edu.utn.frc.tup.piv.llm.harness;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.GoldenSetProposalProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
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
import ar.edu.utn.frc.tup.piv.llm.it.AbstractIntegrationIT;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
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
  @Autowired AuthoringJobRunner authoringRunner;
  @Autowired GoldenSetProposalProperties proposalProperties;
  @Autowired CalibrationRepetitionProperties calibrationProperties;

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

  @Test
  void correrTanda() throws Exception {
    HarnessSettings settings = HarnessSettings.fromSystemProperties();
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
      writeReport(settings, checkpoint, stop);
    }
    if (stop != null) {
      LOG.warn(stop);
    } else if (settings.golden() == GoldenKind.GENERATED && settings.provider() == Provider.FAKE) {
      verifyFakeGenerated(settings, checkpoint);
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
    CallStats stats = callsSince(settings.model(), start);
    String finishReason = fake != null ? fake.finishReasonsSince(mark) : stats.outcomes();
    return new RunRecord(key, index, category, failureCode, durationMs, stats.calls(), stats.tokens(),
        finishReason, extract, noise, Instant.now().toString(), setName, promptCheck);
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
    UUID deployment = activateEvaluator(ctx.settings().model(), ctx.baseUrl(), ctx.secrets(), ctx.fake() != null);
    jdbc.update("update llm.model_deployments set state = 'ENABLED' where id = ?", deployment);
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
            + " updated_at) values (?, 'generator', ?, true, now()) on conflict (organization_id, function)"
            + " do update set model_deployment_id = excluded.model_deployment_id, enabled = true, updated_at = now()",
        TestOrganization.ID, deployment);
  }

  /**
   * Pide la propuesta por la API del servicio y espera su estado terminal, procesando la cola de autoría.
   * Un reintento interno del trabajo (vuelve a QUEUED) no la abandona: la espera propia es mayor que
   * {@code RUN_TIMEOUT}, que sigue rigiendo las corridas de calibración.
   */
  private JsonNode propose(ObjectNode requestBody, Duration timeout) throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    String base = "/api/llm/courses/" + course + "/synthetic-golden-set-cases";
    JsonNode proposal = body(mvc.perform(asHumanTeacher(post(base), course)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .header("X-Request-Id", "harness-gen-" + UUID.randomUUID())
            .content(json.writeValueAsString(requestBody)))
        .andExpect(status().isAccepted()));
    String proposalId = proposal.path("id").asText();
    long deadline = System.nanoTime() + timeout.toNanos();
    while (!isAuthoringTerminal(proposal.path("state").asText()) && System.nanoTime() < deadline) {
      boolean ran = authoringRunner.runNext();
      proposal = body(mvc.perform(asHumanTeacher(get(base + "/" + proposalId), course))
          .andExpect(status().isOk()));
      if (!ran && !isAuthoringTerminal(proposal.path("state").asText())) {
        Thread.sleep(1_000);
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
    try {
      Launched launched = launch(ctx, HarnessGenerated.bundle(set, generated, variant.skills()));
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
    CallStats stats = callsSince(settings.model(), start);
    String finishReason = fake != null ? fake.finishReasonsSince(mark) : stats.outcomes();
    RunRecord record = new RunRecord(key, generated.index(), category, failureCode, durationMs, stats.calls(),
        stats.tokens(), finishReason, extract, false, Instant.now().toString(), generated.setName(), promptCheck);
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

  /**
   * Registra y activa el despliegue del evaluador. Con el proveedor real la credencial lleva la key
   * cifrada y el header de sesión de OpenCode Go; el valor de la key nunca se imprime.
   */
  private UUID activateEvaluator(String modelId, String baseUrl, String secrets, boolean fake) {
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
    return deployment.id();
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
    if (settings.golden() == GoldenKind.GENERATED) {
      header.append(budgetNote(settings, checkpoint, stop != null));
    }
    if (stop != null) {
      header.append("Tanda interrumpida. ").append(stop).append("\n\n");
    }
    String markdown = header + HarnessReportWriter.render(title, variants);
    if (settings.golden() == GoldenKind.GENERATED) {
      markdown += "\n" + generatedSection(settings, checkpoint, prefix);
    }
    Files.writeString(settings.reportDir().resolve("harness-medicion-" + today + ".md"), markdown);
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
