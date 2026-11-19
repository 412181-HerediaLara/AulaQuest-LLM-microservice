package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Every class that runs outside a request (a {@code @Scheduled} job, a Kafka or
 * application event listener) has no Gateway organization on its thread. If it
 * chooses a model, a key, a budget or funds, it has to bind the organization of
 * the row it processes first; otherwise the repositories answer the generic 404
 * or, worse, a future change reads another organization's configuration.
 *
 * <p>The ITs cannot catch a missing binding: they run the workers on the test
 * thread, where {@code AbstractIntegrationIT} already bound the test
 * organization. So this walk is the guard: a class binds itself, delegates to a
 * class that binds, or is listed with the reason it needs no organization.
 */
class WorkerOrganizationBindingCoverageTest {
  private static final Path SOURCES = Path.of("src", "main", "java");
  private static final Pattern RUNS_OUTSIDE_A_REQUEST = Pattern.compile(
      "@(Scheduled|KafkaListener|EventListener|TransactionalEventListener)\\b");
  private static final List<String> BINDS = List.of("bindOrganization", "RowOrganizationScope");

  /** Thin workers whose single collaborator binds the organization of the row it claims. */
  private static final Map<String, String> DELEGATES = Map.ofEntries(
      entry("AuthoringRequestWorker", "PracticalChangeSetJobRunner"),
      entry("GenerationRequestWorker", "GenerationJobRunner"),
      entry("EvaluatorAuthoringWorker", "AuthoringJobRunner"),
      entry("RagReindexWorker", "RagReindexService"),
      entry("RagIngestionJobWorker", "RagMaterialIndexer"),
      entry("EvaluationDoubtReleaseWorker", "EvaluationDoubtReleaseService"));

  private static final String NO_MODEL = "no elige modelo, key, tope ni fondos";
  private static final String NOTIFIES = "encola avisos o marca filas: " + NO_MODEL;

  /** Classes that never choose a model, key, budget or funds of an organization. */
  private static final Map<String, String> WITHOUT_ORGANIZATION = Map.ofEntries(
      entry("ActivePolicyRefreshJob", "recarga en memoria la política de moderación activa de cada organización: " + NO_MODEL),
      entry("AgentMentionRetentionWorker", "borra menciones vencidas: " + NO_MODEL),
      entry("CalibrationDriftListener",
          "mide la deriva tras confirmarse una corrección, en el hilo de esa petición: " + NO_MODEL),
      entry("CalibrationVerificationScheduler", "crea ventanas de verificación diarias: " + NO_MODEL),
      entry("CalibrationVerificationWorker", "registra ventanas de verificación: " + NO_MODEL),
      entry("CourseAiToggledListener", "invalida la caché del modo de IA del curso: " + NO_MODEL),
      entry("DeploymentCapabilityRefreshWorker",
          "lee el catálogo del proveedor con la key del mismo modelo, sin inferir: no elige modelo ni key"),
      entry("EventOutboxRelay", "publica el outbox en Kafka: " + NO_MODEL),
      entry("GatewayEconomicRecoveryReadiness", "comprueba la configuración al arrancar: " + NO_MODEL),
      entry("GatewayEconomicRecoveryWorker", "recupera hechos técnicos del ledger, sin reenviar ni cobrar"),
      entry("IncidentNotificationListener", NOTIFIES),
      entry("RetryExhaustedNotificationListener", NOTIFIES),
      entry("SkillIncidentCloneListener", NOTIFIES),
      entry("ScoreModifierAppliedListener", "consumidor STUB inactivo (D-133): " + NO_MODEL),
      entry("ScoreResolvedNotificationListener", "consumidor STUB inactivo (D-133): " + NO_MODEL),
      entry("HelpManualIndexingReaper", "marca FAILED los manuales sin avance: " + NO_MODEL),
      entry("HelpSessionCleanupWorker", "borra sesiones de ayuda vencidas: " + NO_MODEL),
      entry("CopilotSessionPurgeWorker", "borra sesiones del copiloto vencidas por fecha: " + NO_MODEL),
      entry("JwksRefreshJob", "refresca el JWKS: " + NO_MODEL),
      entry("LegacyCredentialSecretsMigration", "pasa secretos locales al Vault, sin invocar proveedores"),
      entry("MaterialSectionBackfillWorker", "completa secciones desde Cursos: " + NO_MODEL),
      entry("ModerationEvidencePurgeJob", "purga evidencia vencida: " + NO_MODEL),
      entry("ModerationRemoderationExpiryWorker", "vence trabajos de la cola sin clasificar: " + NO_MODEL),
      entry("ModerationReversalListener", "aplica la reversión de una decisión sin clasificar: " + NO_MODEL),
      entry("OpenAnswerMaterialCheck", "avisa al arrancar: " + NO_MODEL),
      entry("ParameterCatalogPublisher", "declara parámetros a Backoffice: " + NO_MODEL),
      entry("ParameterEventListener", "reconstruye la caché de parámetros: " + NO_MODEL),
      entry("PendingEvaluationWorker", "solo pasa a RUNNING la evaluación pendiente: " + NO_MODEL),
      entry("RagDeferredIngestionResumeWorker", "reencola ingestas diferidas: " + NO_MODEL),
      entry("RagHeartbeatScheduler", "renueva leases: " + NO_MODEL),
      entry("RagIngestionObservationWorker", "observa cierres de ingesta: " + NO_MODEL),
      entry("RagMetrics", "publica métricas: " + NO_MODEL),
      entry("RecalibrationScheduler",
          "encola corridas solo de los cursos de la organización dueña del modelo (WorkerOrganizationIsolationIT); "
              + "cada una fija su organización en CalibrationRunWorker"));

  @Test
  void everyClassRunningOutsideARequestBindsItsRowsOrganization() {
    Map<String, String> unbound = new TreeMap<>();
    sources().forEach((name, source) -> {
      if (!RUNS_OUTSIDE_A_REQUEST.matcher(source).find() || binds(source)
          || DELEGATES.containsKey(name) || WITHOUT_ORGANIZATION.containsKey(name)) {
        return;
      }
      unbound.put(name, "");
    });
    assertThat(unbound.keySet()).as("workers o listeners sin organización fijada ni motivo").isEmpty();
  }

  @Test
  void everyDelegateBindsAndEveryEntryStillRunsOutsideARequest() {
    var sources = sources();
    assertThat(DELEGATES.values()).allSatisfy(target ->
        assertThat(binds(sources.getOrDefault(target, ""))).as(target + " fija la organización").isTrue());
    Set<String> listed = new java.util.HashSet<>(DELEGATES.keySet());
    listed.addAll(WITHOUT_ORGANIZATION.keySet());
    assertThat(listed).allSatisfy(name -> assertThat(sources.getOrDefault(name, ""))
        .as(name + " sigue corriendo fuera de un request").containsPattern(RUNS_OUTSIDE_A_REQUEST));
  }

  private static boolean binds(String source) {
    return BINDS.stream().anyMatch(source::contains);
  }

  private static Map<String, String> sources() {
    try (Stream<Path> files = Files.walk(SOURCES)) {
      Map<String, String> sources = new TreeMap<>();
      files.filter(path -> path.toString().endsWith(".java")).forEach(path -> sources.put(
          path.getFileName().toString().replace(".java", ""), read(path)));
      return sources;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static String read(Path path) {
    try {
      return Files.readString(path);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

}
