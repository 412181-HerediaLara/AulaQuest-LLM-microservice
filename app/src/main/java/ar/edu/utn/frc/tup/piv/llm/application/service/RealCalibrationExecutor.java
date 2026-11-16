package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationThresholds;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAutoActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationDeviations;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ScoreMedian;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ProfileHash;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Executes a claimed run against the provider through the sole internal AI
 * gateway. */
@Service
public class RealCalibrationExecutor {
  /** Logger para fallas de ejecución de una corrida. */
  private static final Logger LOG = LoggerFactory.getLogger(RealCalibrationExecutor.class);
  /** Código de la falla sintética que cierra los casos que no se pudieron
   * invocar por el tope de tiempo de la corrida. */
  static final String FAILURE_TIME_BUDGET_EXCEEDED = "CALIBRATION_TIME_BUDGET_EXCEEDED";
  /** Escala para expresar el progreso de la corrida como porcentaje entero. */
  private static final int PROGRESS_SCALE = 100;
  /** Etapa de corrida que habilita/excluye el deployment de la plataforma. */
  private static final String STAGE_PLATFORM = "PLATFORM";
  /** Código de falla si el curso no tiene IA (#prob-curso-sin-ia-sin-llm). */
  public static final String FAILURE_AI_DISABLED = "AI_DISABLED";
  /** Código de falla si Cursos no conoce la cohorte. */
  public static final String FAILURE_COHORT_NOT_FOUND = "COURSE_COHORT_NOT_FOUND";
  /** Código de falla si no se pudo confirmar el permiso de calibración. */
  public static final String FAILURE_DEPENDENCY_UNAVAILABLE =
      "CALIBRATION_DEPENDENCY_UNAVAILABLE";
  /** Detalle seguro para el rechazo por curso sin IA. */
  private static final String DETAIL_AI_DISABLED = "Este curso no usa IA.";
  /** Detalle seguro para la cohorte inexistente. */
  private static final String DETAIL_COHORT_NOT_FOUND =
      "La cohorte no existe o está dada de baja.";
  /** Detalle seguro para la dependencia no disponible. */
  private static final String DETAIL_DEPENDENCY_UNAVAILABLE =
      "No se pudo confirmar el permiso de calibración con Cursos. Reintentá más tarde.";
  /** Repositorio de corridas de calibración. */
  private final CalibrationRunExecutionPort runs;
  /** Repositorio de credenciales de proveedor, para uso/activación de
   * deployments. */
  private final CalibrationCredentialPort usage;
  /** Puerto cohesivo de invocación y capacidades para calibración. */
  private final CalibrationProviderPort provider;
  /** Mapper Jackson usado para parsear la respuesta del evaluador y auditar
   * settings. */
  private final ObjectMapper json;
  /** Política de settings de inferencia, capability-driven. */
  private final CalibrationInferencePolicy policy;
  /** Versión del conjunto de skills con la que corre cada calibración. */
  private final Optional<CalibrationSkillsVersions> skillsVersions;
  /** Prompts de evaluación y parseo de la respuesta del proveedor. */
  private final CalibrationEvaluationPrompts prompts;
  /** Cuota agregada del evaluador. */
  private final CalibrationQuotaReservation quota;
  /** Cierra la corrida y publica su resultado de calibración en el outbox. */
  private final CalibrationResultPublisher publisher;
  /** Asigna EVALUATOR al modelo que aprueba la calibración institucional. */
  private final CalibratedEvaluatorPromotion promotion;
  /** Guarda de disponibilidad de IA por cohorte (#prob-curso-sin-ia-sin-llm).
   */
  private final CourseAiGuard guard;
  /** Activa sola la calibración de curso aprobada; nulo cuando no hay
   * activación automática. */
  private final CalibrationAutoActivationPort activation;
  /** Umbrales de calibración (`llm.calibration.verdict`) con los que se decide
   * si la corrida aprueba. */
  private final CalibrationThresholds limits;
  /** Repeticiones por caso (`llm.calibration.repetitions`): cada caso se evalúa
   * así de veces y se usa la mediana. */
  private final int repetitions;
  /** Timeout de cada llamada al proveedor (`llm.calibration.call-timeout-ms`).
   */
  private final Duration callTimeout;
  /** Tope de tiempo de la corrida desde la primera llamada
   * (`llm.calibration.time-budget-ms`). */
  private final Duration timeBudget;
  /** Reloj que mide el tope de tiempo y la duración de la corrida. */
  private final Clock clock;

  @Autowired
  RealCalibrationExecutor(
      CalibrationRunExecutionPort runsParam,
      CalibrationCredentialPort usageParam,
      CalibrationProviderPort providerParam,
      CalibrationExecutorDependencies dependenciesParam,
      CalibrationOutcomeHandlers handlersParam,
      CourseAiGuard guardParam) {
    CalibrationOutcomeHandlers handlers = Objects.requireNonNull(handlersParam, "handlers es obligatorio");
    this.promotion = handlers.promotion();
    this.runs = Objects.requireNonNull(runsParam, "runs es obligatorio");
    this.usage = Objects.requireNonNull(usageParam, "usage es obligatorio");
    this.provider = Objects.requireNonNull(providerParam, "provider es obligatorio");
    this.publisher = handlers.publisher();
    CalibrationExecutorDependencies dependencies =
        Objects.requireNonNull(dependenciesParam, "dependencies es obligatorio");
    this.limits = Objects.requireNonNull(dependencies.limits(), "limits es obligatorio");
    this.json = Objects.requireNonNull(dependencies.json(), "json es obligatorio");
    this.policy = Objects.requireNonNull(dependencies.policy(), "policy es obligatorio");
    this.repetitions = Objects.requireNonNull(dependencies.repetitions(), "repetitions es obligatorio")
        .repetitions();
    CalibrationTimingProperties timing =
        Objects.requireNonNull(dependencies.timing(), "timing es obligatorio");
    this.callTimeout = timing.callTimeout();
    this.timeBudget = timing.timeBudget();
    this.clock = Objects.requireNonNull(dependencies.clock(), "clock es obligatorio");
    this.quota = new CalibrationQuotaReservation(
        Objects.requireNonNull(dependencies.budget(), "budget es obligatorio"), runsParam,
        this.publisher);
    this.skillsVersions = Optional.of(new CalibrationSkillsVersions(
        Objects.requireNonNull(dependencies.skills(), "skills es obligatorio")));
    this.prompts = new CalibrationEvaluationPrompts(json);
    this.guard = guardParam;
    this.activation = handlers.activation();
  }

  RealCalibrationExecutor(
      CalibrationRunExecutionPort runsParam,
      CalibrationCredentialPort usageParam,
      CalibrationProviderPort providerParam,
      CalibrationExecutorDependencies dependenciesParam,
      CalibrationResultPublisher publisherParam,
      CalibratedEvaluatorPromotion promotionParam,
      CourseAiGuard guardParam) {
    this(runsParam, usageParam, providerParam, dependenciesParam,
        new CalibrationOutcomeHandlers(publisherParam, promotionParam, null), guardParam);
  }

  RealCalibrationExecutor(
      CalibrationRunExecutionPort runsParam,
      CalibrationCredentialPort usageParam,
      CalibrationProviderPort providerParam,
      CalibrationExecutorDependencies dependenciesParam,
      CalibrationResultPublisher publisherParam,
      CalibratedEvaluatorPromotion promotionParam) {
    this(runsParam, usageParam, providerParam, dependenciesParam, publisherParam, promotionParam, null);
  }

  /** Ejecuta una corrida ya reclamada contra el proveedor asignado.
   * @param runId id de la corrida de calibración a ejecutar */
  public void execute(UUID runId) {
    CalibrationRunExecution execution = null;
    UUID reservationId = null;
    boolean executionCompleted = false;
    Instant runStart = clock.instant();
    var measuredUsage = new CalibrationUsage(clock, timeBudget);
    Map<UUID, CalibrationRunExecutionPort.ReusedCase> reused = Map.of();
    try {
      execution = runs.loadExecution(runId);
      // Una corrida derivada reutiliza las salidas guardadas de su original; solo
      // los casos que no se reutilizan llaman al proveedor (y consumen cupo).
      reused = runs.loadReusedCases(runId);
      if (execution.content().cases().isEmpty()) {
        throw new IllegalStateException("El Golden Set publicado no contiene casos");
      }
      if (execution.courseId() != null && guard != null) {
        CalibrationPermission permission = guard.calibrationPermission(execution.courseId());
        if (permission != CalibrationPermission.ALLOWED) {
          failForPermission(runId, execution.courseId(), permission);
          return;
        }
      }
      var credential =
          usage
              .get(execution.run().deployment().credentialId())
              .filter(value -> "ACTIVE".equals(value.status().state()))
              .orElseThrow(
                  () -> new IllegalStateException("La credencial del deployment no está activa"));
      var settings =
          policy.resolve(
              provider.capabilitiesFor(
                  execution.run().deployment().providerKey(), execution.run().deployment().modelId()),
              seedOf(execution));

      // Los umbrales son una precondición para poder juzgar la corrida. Resolverlos
      // antes de reservar o invocar evita gastar en una corrida sin veredicto.
      var thresholds = thresholdsOf(execution);
      // La cuota se reserva por llamadas al proveedor: cada caso se invoca `repetitions` veces.
      // Sin llamadas (corrección de notas o re-veredicto) no hay nada que reservar.
      int calls = (execution.content().cases().size() - reusedCount(execution, reused)) * repetitions;
      if (quota != null && calls > 0) {
        CalibrationQuotaReservation.Attempt attempt = quota.reserve(runId, execution.courseId(), calls);
        if (!attempt.proceed()) {
          return;
        }
        reservationId = attempt.reservationId();
      }

      boolean passed =
          executeRubric(runId, execution, credential, settings, thresholds, measuredUsage, reused);
      executionCompleted = true;
      // El gasto ya ocurrió: se liquida antes de promover, así una promoción
      // que falla no deja la reserva tomada ni el consumo sin registrar. Una
      // liquidación que falla tampoco impide promover al modelo aprobado.
      RuntimeException billingFailure = null;
      if (reservationId != null) {
        try {
          quota.consume(reservationId, measuredUsage.total());
        } catch (RuntimeException failure) {
          billingFailure = failure;
        }
      }
      settlePlatformOutcome(execution, passed);
      activateCoursePassed(runId, execution, passed);
      if (billingFailure != null) {
        throw billingFailure;
      }
    } catch (Exception failure) {
      handleFailure(runId, execution, reservationId, executionCompleted, measuredUsage, failure);
    } finally {
      logRunSummary(runId, execution, runStart, measuredUsage);
    }
  }

  /** Deja en el log la duración total de la corrida, sus llamadas y sus casos,
   * al terminar con éxito o con falla. Sin prompts ni respuestas.
   * @param runId corrida que terminó
   * @param execution datos de la corrida, o nulo si no se pudieron cargar
   * @param runStart instante en que empezó la ejecución
   * @param measuredUsage llamadas hechas por la corrida */
  private void logRunSummary(UUID runId, CalibrationRunExecution execution, Instant runStart,
      CalibrationUsage measuredUsage) {
    int cases = execution == null ? 0 : execution.content().cases().size();
    LOG.info("Corrida de calibración {} terminada en {} ms: {} llamadas al proveedor, {} casos",
        runId, Duration.between(runStart, clock.instant()).toMillis(), measuredUsage.invocations(), cases);
  }

  /** Cierra la corrida con el código que corresponde al permiso informado por
   * Cursos.
   * @param runId corrida rechazada
   * @param courseId cohorte de la corrida
   * @param permission permiso informado por la guarda */
  private void failForPermission(UUID runId, UUID courseId, CalibrationPermission permission) {
    String code;
    String detail;
    switch (permission) {
      case DENIED -> {
        code = FAILURE_AI_DISABLED;
        detail = DETAIL_AI_DISABLED;
      }
      case NOT_FOUND -> {
        code = FAILURE_COHORT_NOT_FOUND;
        detail = DETAIL_COHORT_NOT_FOUND;
      }
      case UNAVAILABLE -> {
        code = FAILURE_DEPENDENCY_UNAVAILABLE;
        detail = DETAIL_DEPENDENCY_UNAVAILABLE;
      }
      default -> {
        code = FAILURE_DEPENDENCY_UNAVAILABLE;
        detail = DETAIL_DEPENDENCY_UNAVAILABLE;
      }
    }
    publisher.failAndPublish(runId, courseId, code, detail);
  }

  private void handleFailure(UUID runId, CalibrationRunExecution execution,
      UUID reservationId, boolean executionCompleted, CalibrationUsage measuredUsage, Exception failure) {
    if (executionCompleted) {
      // La corrida ya quedó cerrada; lo que falla después es la liquidación de
      // la cuota o la promoción. No hay reintento, así que se registra la
      // causa.
      LOG.error("Falló la liquidación posterior a la corrida {}", runId, failure);
      return;
    }
    if (reservationId != null) {
      settleFailedRunQuota(runId, reservationId, measuredUsage);
    }
    CalibrationFailureReport.record(runId, failure);
    var diagnostic = CalibrationFailureReport.diagnose(failure, modelIdOf(execution));
    publisher.failAndPublish(runId, execution == null ? null : execution.courseId(),
        diagnostic.code(), diagnostic.detail());
    // Solo una respuesta mal formada saca al modelo del destino: un límite, una
    // credencial o una dependencia caída no dicen nada de él y dejarían a los
    // cursos sin modelo para calibrar.
    if (execution != null && STAGE_PLATFORM.equals(execution.run().identity().stage())
        && diagnostic.blamesModel()) {
      usage.excludeFromCalibrationTarget(execution.run().deployment().id());
    }
  }

  private void settleFailedRunQuota(UUID runId, UUID reservationId, CalibrationUsage measuredUsage) {
    var total = measuredUsage.total();
    if (total.calls() == 0) {
      quota.release(runId, reservationId);
      return;
    }
    try {
      quota.consume(reservationId, total);
    } catch (RuntimeException settlementFailure) {
      LOG.error("No se pudo conciliar el uso parcial de la calibración {} [tipo={}]",
          runId, settlementFailure.getClass().getSimpleName());
    }
  }

  private boolean executeRubric(
      UUID runId,
      CalibrationRunExecution execution,
      CalibrationCredential credential,
      CalibrationInferencePolicy.EffectiveSettings settings,
      CalibrationMetrics.Thresholds thresholds,
      CalibrationUsage measuredUsage,
      Map<UUID, CalibrationRunExecutionPort.ReusedCase> reused)
      throws com.fasterxml.jackson.core.JsonProcessingException {
    if (execution.content().rubricKind() == null
        || "DEFAULT_INSTITUTIONAL".equalsIgnoreCase(execution.content().rubricKind())) {
      return executeStandardRubric(runId, execution, credential, settings, thresholds, measuredUsage, reused);
    }
    return executeModularRubric(runId, execution, credential, settings, thresholds, measuredUsage, reused);
  }

  // Usa umbrales fijos y conserva respuestas para conciliar el consumo.
  private boolean executeStandardRubric(
      UUID runId,
      CalibrationRunExecution execution,
      CalibrationCredential credential,
      CalibrationInferencePolicy.EffectiveSettings settings,
      CalibrationMetrics.Thresholds thresholds,
      CalibrationUsage measuredUsage,
      Map<UUID, CalibrationRunExecutionPort.ReusedCase> reused)
      throws com.fasterxml.jackson.core.JsonProcessingException {
    int total = execution.content().cases().size();
    int completed = 0;
    String fingerprint = null;
    List<CalibrationMetrics.CaseScores> all = new ArrayList<>();
    List<CaseFailure> failed = new ArrayList<>();
    String profileHash = profileHash(execution);
    for (var item : execution.content().cases()) {
      CalibrationRunExecutionPort.ReusedCase reusedCase = reused.get(item.id());
      RepeatedScores<Dimension> repeated;
      if (reusedCase != null) {
        repeated = RepeatedScores.reused(dimensionScores(reusedCase.median()), reusedCase.repetitions());
      } else {
        String prompt = prompts.prompt(execution.content().rubric(), item, execution.content().userPrompt());
        repeated = repeatCase(new CaseSlot(runId, completed + 1, total), execution,
            credential, prompt, settings, measuredUsage, text -> parseScores(text, profileHash));
      }
      if (repeated.failed()) {
        failed.add(caseFailed(runId, completed + 1, total, repeated.failure()));
      } else {
        if (repeated.fingerprint() != null) {
          fingerprint = repeated.fingerprint();
        }
        Map<Dimension, Integer> model = repeated.median();
        runs.saveCase(runId, item, model, execution.scoring().weights(), repeated.repetitions());
        all.add(new CalibrationMetrics.CaseScores(item.humanScores(), model));
      }
      runs.progress(runId, ++completed * PROGRESS_SCALE / total);
    }
    failIfCasesUnresolved(runId, total, failed);
    var metrics = CalibrationMetrics.assess(all, execution.scoring().weights(), thresholds);
    runs.recordInference(runId, json.writeValueAsString(settings.auditView()), fingerprint);
    publisher.completeAndPublish(runId, execution.courseId(), metrics,
        CalibrationDeviations.maxPerDimension(all));
    recordVerdict(
        runId,
        execution.run().deployment().modelId(),
        metrics,
        thresholds,
        all.stream().map(item -> named(item.humanScores())).toList(),
        all.stream().map(item -> named(item.modelScores())).toList());
    return metrics.passed();
  }

  private CalibrationProviderReply invokeCase(
      CalibrationRunExecution execution,
      CalibrationCredential credential,
      String prompt,
      CalibrationInferencePolicy.EffectiveSettings settings) {
    return AiCallScope.with(
        new AiCallAttribution(AiCallDomain.PLATFORM, execution.courseId(), null), () -> provider.invoke(
        execution.run().deployment().id(),
        credential,
        new CalibrationProviderInvocation(execution.run().deployment().modelId(), prompt,
            settings.settings(), callTimeout)));
  }

  // Usa umbrales fijos y conserva respuestas para conciliar el consumo.
  private boolean executeModularRubric(
      UUID runId,
      CalibrationRunExecution execution,
      CalibrationCredential credential,
      CalibrationInferencePolicy.EffectiveSettings settings,
      CalibrationMetrics.Thresholds thresholds,
      CalibrationUsage measuredUsage,
      Map<UUID, CalibrationRunExecutionPort.ReusedCase> reused)
      throws com.fasterxml.jackson.core.JsonProcessingException {
    int total = execution.content().cases().size();
    int completed = 0;
    String fingerprint = null;
    CalibrationRunExecution.EffectiveProfile compiledProfile =
        runs.loadEffectiveProfile(runId).orElse(null);
    String effectiveProfile = compiledProfile == null ? null : compiledProfile.canonicalContent();
    String profileHash = compiledProfile == null ? profileHash(execution) : compiledProfile.profileHash();
    List<CalibrationEvaluatorSkill> activeSkills = compiledProfile != null || execution.courseId() == null
        ? List.of()
        : skillsVersions.map(versions -> versions.beginRun(runId, execution.courseId()))
            .orElseGet(List::of);
    List<Map<String, Integer>> allHuman = new ArrayList<>();
    List<Map<String, Integer>> allModel = new ArrayList<>();
    List<CaseFailure> failed = new ArrayList<>();
    for (var item : execution.content().cases()) {
      CalibrationRunExecutionPort.ReusedCase reusedCase = reused.get(item.id());
      RepeatedScores<String> repeated;
      if (reusedCase != null) {
        repeated = RepeatedScores.reused(reusedCase.median(), reusedCase.repetitions());
      } else {
        String prompt =
            promptModular(execution.content().rubric(), item, activeSkills, execution.content().userPrompt(),
                effectiveProfile);
        repeated = repeatCase(new CaseSlot(runId, completed + 1, total), execution,
            credential, prompt, settings, measuredUsage,
            text -> parseScoresModular(text, execution.content().dimensionKeys(), profileHash));
      }
      if (repeated.failed()) {
        failed.add(caseFailed(runId, completed + 1, total, repeated.failure()));
      } else {
        if (repeated.fingerprint() != null) {
          fingerprint = repeated.fingerprint();
        }
        Map<String, Integer> dynamicScores = repeated.median();
        runs.saveCaseModular(runId, item, dynamicScores, execution.scoring().dynamicWeights(),
            repeated.repetitions());
        allHuman.add(item.dynamicHumanScores());
        allModel.add(dynamicScores);
      }
      runs.progress(runId, ++completed * PROGRESS_SCALE / total);
    }
    failIfCasesUnresolved(runId, total, failed);
    var metrics = CalibrationMetrics.assessDynamic(
        allHuman, allModel, execution.scoring().dynamicWeights(), thresholds);
    runs.recordInference(runId, json.writeValueAsString(settings.auditView()), fingerprint);
    boolean outdated = skillsChanged(runId, execution);
    if (outdated) {
      // Se cierra y expira sin evento: anunciar su resultado haría que Cursos
      // habilite IA con una corrida que ya no se puede activar.
      runs.finish(runId, metrics.passed(), metrics.maeFinal(), metrics.maxIndividualError());
      runs.expire(runId, "SKILLS_CHANGED");
    } else {
      publisher.completeAndPublish(runId, execution.courseId(), metrics,
          CalibrationDeviations.maxPerDimension(allHuman, allModel));
    }
    recordVerdict(runId, execution.run().deployment().modelId(), metrics,
        thresholds, allHuman, allModel);
    return metrics.passed() && !outdated;
  }

  /** Indica si el curso cambió sus skills mientras corría la calibración.
   * @param runId corrida que termina
   * @param execution datos de la corrida
   * @return true si la versión de skills registrada ya no es la vigente */
  private boolean skillsChanged(UUID runId, CalibrationRunExecution execution) {
    return execution.courseId() != null
        && skillsVersions
            .map(versions -> versions.isOutdated(runId, execution.courseId()))
            .orElse(false);
  }

  // Si la corrida terminó sin cumplir los umbrales, deja dicho por qué y qué
  // hacer. Solo usa puntajes y umbrales, nunca texto del modelo.
  private void recordVerdict(
      UUID runId,
      String modelId,
      CalibrationMetrics.Result metrics,
      CalibrationMetrics.Thresholds thresholds,
      List<Map<String, Integer>> human,
      List<Map<String, Integer>> model) {
    String detail =
        CalibrationVerdict.explain(
            modelId,
            metrics.maeFinal(),
            metrics.maxIndividualError(),
            metrics.maxCaseFinalError(),
            CalibrationVerdict.worst(human, model),
            thresholds);
    if (detail != null) {
      runs.recordVerdict(runId, CalibrationVerdict.CODE, detail);
    }
  }

  private static String modelIdOf(CalibrationRunExecution execution) {
    return execution == null ? null : execution.run().deployment().modelId();
  }

  /** Cuenta los casos de la corrida que se reutilizan de la original.
   * @param execution datos de la corrida
   * @param reused casos reutilizables por id de caso
   * @return cantidad de casos sin llamada al proveedor */
  private static int reusedCount(CalibrationRunExecution execution,
      Map<UUID, CalibrationRunExecutionPort.ReusedCase> reused) {
    return (int) execution.content().cases().stream().filter(item -> reused.containsKey(item.id())).count();
  }

  /** @param named notas por nombre de dimensión, como se guardan
   * @return notas por dimensión */
  private static Map<Dimension, Integer> dimensionScores(Map<String, Integer> named) {
    Map<Dimension, Integer> scores = new java.util.EnumMap<>(Dimension.class);
    named.forEach((name, score) -> scores.put(Dimension.valueOf(name), score));
    return scores;
  }

  /** Pasa las repeticiones a claves de texto, tal como se guardan.
   * @param repetitions repeticiones válidas por clave
   * @param <K> tipo de la clave de dimensión
   * @return repeticiones con la clave como texto */
  private static <K> List<Map<String, Integer>> keyNames(List<Map<K, Integer>> repetitions) {
    List<Map<String, Integer>> named = new ArrayList<>(repetitions.size());
    for (Map<K, Integer> repetition : repetitions) {
      Map<String, Integer> byName = new java.util.LinkedHashMap<>();
      repetition.forEach((key, score) ->
          byName.put(key instanceof Dimension dimension ? dimension.name() : String.valueOf(key), score));
      named.add(byName);
    }
    return named;
  }

  private static Map<String, Integer> named(Map<Dimension, Integer> scores) {
    var byName = new java.util.LinkedHashMap<String, Integer>();
    scores.forEach((dimension, score) -> byName.put(dimension.name(), score));
    return byName;
  }

  // Registra la forma (no el contenido) de una respuesta inválida y arma la
  // excepción con el caso que falló. La respuesta cruda nunca se registra.
  private MalformedCaseResponseException malformed(
      UUID runId, int caseNumber, int total, String raw, IllegalArgumentException cause) {
    LOG.warn(
        "Respuesta con formato inválido en la corrida {}, caso {} de {}: {}",
        runId,
        caseNumber,
        total,
        ResponseShape.describe(json, raw));
    return new MalformedCaseResponseException(caseNumber, total, cause);
  }

  /** Umbrales de calibración de una corrida (`llm.calibration.verdict`): son
   * los mismos para todas las corridas, pero la institucional y las de curso
   * piden su propio método.
   * @param execution corrida ya ejecutada
   * @return los umbrales con los que se juzga la corrida */
  private CalibrationMetrics.Thresholds thresholdsOf(CalibrationRunExecution execution) {
    return STAGE_PLATFORM.equals(execution.run().identity().stage())
        ? limits.forInstitutionalRun()
        : limits.forRun(execution.courseId());
  }

  /** T-658: una corrida institucional aprobada pasa a ser el modelo de
   * EVALUATOR; desaprobada, sale del target de calibración.
   * @param execution corrida ya ejecutada
   * @param passed true si la corrida pasó los umbrales de calibración
   *     (`llm.calibration.verdict`) */
  private void settlePlatformOutcome(CalibrationRunExecution execution, boolean passed) {
    if (STAGE_PLATFORM.equals(execution.run().identity().stage())) {
      if (passed) {
        promotion.promote(execution.run().deployment().id(), execution.run().identity().id());
      } else {
        usage.excludeFromCalibrationTarget(execution.run().deployment().id());
      }
    }
  }

  /** Activa sola como calibración vigente del curso la corrida de curso
   * aprobada. Un fallo de activación no reabre la corrida: queda aprobada y el
   * docente puede activarla a mano.
   * @param runId corrida que terminó
   * @param execution datos de la corrida
   * @param passed true si la corrida aprobó (ya descontada la desactualización
   *     por skills) */
  private void activateCoursePassed(UUID runId, CalibrationRunExecution execution, boolean passed) {
    if (!passed || activation == null || execution.courseId() == null
        || STAGE_PLATFORM.equals(execution.run().identity().stage())) {
      return;
    }
    try {
      activation.activateIfCurrent(execution.courseId(), runId);
    } catch (RuntimeException failure) {
      LOG.error("No se pudo activar sola la calibración aprobada {} [tipo={}]",
          runId, failure.getClass().getSimpleName());
    }
  }

  private static String profileHash(CalibrationRunExecution execution) {
    return ProfileHash.sha256(execution.content().rubric() + "\n" + execution.run().deployment().modelId());
  }

  /** @param rubric rúbrica aplicable
   * @param item caso a evaluar
   * @param skills habilidades activas
   * @param userPrompt instrucciones docentes
   * @return prompt de evaluación con rúbrica, instrucciones y habilidades */
  String promptModular(
      String rubric,
      CalibrationCase item,
      List<CalibrationEvaluatorSkill> skills,
      String userPrompt) {
    return prompts.promptModular(rubric, item, skills, userPrompt);
  }

  private String promptModular(String rubric, CalibrationCase item,
      List<CalibrationEvaluatorSkill> skills, String userPrompt, String effectiveProfile) {
    return prompts.promptModular(rubric, item, skills, userPrompt, effectiveProfile);
  }

  private Map<Dimension, Integer> parseScores(String value, String profileHash) {
    return prompts.parseScoresWithServerHash(value, profileHash);
  }

  /** @param value respuesta cruda del evaluador (puede venir con fences de
   *     Markdown)
   * @param dimensionKeys claves de dimensión esperadas
   * @return puntaje entero por dimensión
   * @throws IllegalArgumentException si la respuesta no es JSON válido */
  Map<String, Integer> parseScoresModular(String value, List<String> dimensionKeys) {
    return prompts.parseScoresModular(value, dimensionKeys);
  }

  /** @param value respuesta cruda del evaluador
   * @param dimensionKeys claves de dimensión esperadas
   * @param profileHash hash del perfil activo, calculado por el servidor
   * @return puntaje entero por dimensión
   * @throws IllegalArgumentException si la respuesta no cumple el formato
   *     requerido */
  Map<String, Integer> parseScoresModular(
      String value, List<String> dimensionKeys, String profileHash) {
    return profileHash == null
        ? prompts.parseScoresModular(value, dimensionKeys)
        : prompts.parseScoresModularWithServerHash(value, dimensionKeys, profileHash);
  }

  /** Evalúa un caso {@code repetitions} veces con semillas distintas y devuelve
   * la mediana por clave de las repeticiones válidas. Cada llamada se registra
   * en el uso medido y en el consumo del deployment. Una repetición descartada
   * (mal formada, o con falla del proveedor ya reintentada por el adaptador) se
   * registra con un aviso y se sigue con la siguiente. Si todas fallan, el caso
   * queda fallido: se devuelve su última excepción y no se lanza, para que la
   * corrida siga con los demás casos.
   * @param slot corrida, número del caso desde 1 y cantidad de casos de la
   *     corrida
   * @param execution datos de la corrida
   * @param credential credencial activa del deployment
   * @param prompt prompt de evaluación del caso
   * @param settings settings resueltos con la semilla base de la corrida
   * @param measuredUsage acumulador del uso medido y del tope de tiempo de la
   *     corrida
   * @param parser convierte la respuesta cruda en notas por clave
   * @param <K> tipo de la clave de dimensión
   * @return mediana de las repeticiones válidas y fingerprint de la última
   *     respuesta que lo trae, o el caso fallido con su última excepción */
  private <K> RepeatedScores<K> repeatCase(
      CaseSlot slot,
      CalibrationRunExecution execution,
      CalibrationCredential credential,
      String prompt,
      CalibrationInferencePolicy.EffectiveSettings settings,
      CalibrationUsage measuredUsage,
      Function<String, Map<K, Integer>> parser) {
    UUID runId = slot.runId();
    int caseNumber = slot.caseNumber();
    int total = slot.total();
    List<Map<K, Integer>> valid = new ArrayList<>(repetitions);
    String fingerprint = null;
    CalibrationProviderReply lastReply = null;
    IllegalArgumentException lastInvalid = null;
    ProviderException lastProviderFailure = null;
    boolean lastAttemptInvalid = false;
    for (int repetition = 0; repetition < repetitions; repetition++) {
      CalibrationProviderReply reply;
      try {
        reply = invokeWithinBudget(execution, credential, prompt,
            settingsForRepetition(execution, settings, repetition), measuredUsage);
      } catch (ProviderException failure) {
        lastProviderFailure = failure;
        lastAttemptInvalid = false;
        LOG.warn(
            "Repetición descartada por falla del proveedor en la corrida {}, caso {} de {}, repetición {} de {}: {}",
            runId,
            caseNumber,
            total,
            repetition + 1,
            repetitions,
            describeFailure(failure));
        continue;
      }
      measuredUsage.record(reply);
      usage.recordUsage(
          execution.run().deployment().id(), "EVALUATION", reply.inputTokens(), reply.outputTokens());
      if (reply.providerFingerprint() != null) {
        fingerprint = reply.providerFingerprint();
      }
      lastReply = reply;
      try {
        valid.add(reply.parsed(() -> parser.apply(reply.text())));
      } catch (IllegalArgumentException invalid) {
        lastInvalid = invalid;
        lastAttemptInvalid = true;
        LOG.warn(
            "Repetición descartada por formato inválido en la corrida {}, caso {} de {}, repetición {} de {}: {}; {}",
            runId,
            caseNumber,
            total,
            repetition + 1,
            repetitions,
            ResponseShape.describe(json, reply.text()),
            reply.diagnostic());
      }
    }
    if (!valid.isEmpty()) {
      return new RepeatedScores<>(ScoreMedian.of(valid), fingerprint, null, keyNames(valid));
    }
    // Ninguna repetición sirve: el caso queda fallido con su última excepción.
    if (lastAttemptInvalid) {
      return RepeatedScores.failed(malformed(runId, caseNumber, total, lastReply.text(), lastInvalid));
    }
    return RepeatedScores.failed(lastProviderFailure);
  }

  /** Invoca al proveedor para una repetición, salvo que el tope de tiempo de la
   * corrida ya se haya superado: en ese caso no se llama y la repetición falla
   * por timeout.
   * @param execution corrida
   * @param credential credencial activa del deployment
   * @param prompt prompt de evaluación del caso
   * @param settings settings de la repetición
   * @param measuredUsage acumulador del uso y del reloj de la corrida
   * @return respuesta del proveedor
   * @throws ProviderException si el proveedor falla o si se superó el tope de
   *     tiempo */
  private CalibrationProviderReply invokeWithinBudget(
      CalibrationRunExecution execution,
      CalibrationCredential credential,
      String prompt,
      CalibrationInferencePolicy.EffectiveSettings settings,
      CalibrationUsage measuredUsage) {
    if (measuredUsage.budgetSpent()) {
      throw new ProviderException(FAILURE_TIME_BUDGET_EXCEEDED,
          "La corrida superó el tope de tiempo y no se invocó más al proveedor", null,
          ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
    }
    measuredUsage.startInvocation();
    return invokeCase(execution, credential, prompt, settings);
  }

  /** Caso que no tiene ninguna repetición válida.
   * @param caseNumber número del caso, desde 1
   * @param failure última excepción del caso */
  private record CaseFailure(int caseNumber, RuntimeException failure) { }

  /** Registra un caso fallido con su número y su última excepción, sin prompts
   * ni respuestas.
   * @param runId corrida a la que pertenece
   * @param caseNumber número del caso, desde 1
   * @param total cantidad de casos de la corrida
   * @param failure última excepción del caso
   * @return el caso fallido */
  private static CaseFailure caseFailed(UUID runId, int caseNumber, int total, RuntimeException failure) {
    LOG.warn("Caso {} de {} sin respuesta válida en la corrida {}: {}", caseNumber, total, runId,
        describeFailure(failure));
    return new CaseFailure(caseNumber, failure);
  }

  /** Cierra la corrida si quedó algún caso sin respuesta válida: no se calcula
   * ni publica veredicto, y la corrida falla con la excepción del primer caso
   * fallido, para que {@link #handleFailure} le asigne el código de siempre.
   * @param runId corrida
   * @param total cantidad de casos de la corrida
   * @param failed casos sin respuesta válida, en orden
   * @throws RuntimeException la excepción del primer caso fallido, si lo hay */
  private static void failIfCasesUnresolved(UUID runId, int total, List<CaseFailure> failed) {
    if (failed.isEmpty()) {
      return;
    }
    LOG.warn("{} de {} casos sin respuesta válida: {}", failed.size(), total,
        failed.stream().map(CaseFailure::caseNumber).toList());
    throw failed.get(0).failure();
  }

  /** Describe una falla con datos seguros: código y categoría del proveedor, o
   * el tipo de la excepción. Nunca el mensaje, la respuesta del modelo ni el
   * prompt.
   * @param failure falla a describir
   * @return descripción segura para el log */
  private static String describeFailure(RuntimeException failure) {
    if (failure instanceof ProviderException provider) {
      return "código=" + provider.code() + ", categoría=" + provider.metadata().category()
          + (provider.metadata().httpStatus() == null ? "" : ", HTTP=" + provider.metadata().httpStatus());
    }
    return failure.getClass().getSimpleName();
  }

  /** Settings de una repetición: misma política y capacidades que la corrida,
   * con la semilla base más el número de repetición, así cada llamada es
   * distinta y reproducible.
   * @param execution corrida, de la que sale la semilla base
   * @param settings settings resueltos con la semilla base
   * @param repetition número de repetición, desde 0
   * @return settings con la semilla de esa repetición */
  private CalibrationInferencePolicy.EffectiveSettings settingsForRepetition(
      CalibrationRunExecution execution,
      CalibrationInferencePolicy.EffectiveSettings settings,
      int repetition) {
    return policy.resolve(settings.capabilities(), seedOf(execution) + repetition);
  }

  /** @param execution corrida
   * @return semilla base de la corrida, o 0 si no tiene */
  private static long seedOf(CalibrationRunExecution execution) {
    return execution.inference().seed() == null ? 0L : execution.inference().seed();
  }

  /** Posición de un caso dentro de su corrida.
   * @param runId corrida a la que pertenece el caso
   * @param caseNumber número del caso dentro de la corrida, desde 1
   * @param total cantidad de casos de la corrida */
  private record CaseSlot(UUID runId, int caseNumber, int total) { }

  /** Resultado de las repeticiones de un caso: la mediana de las válidas, o la
   * falla del caso.
   * @param median nota final del caso por clave, o nulo si el caso falló
   * @param fingerprint fingerprint de la última respuesta que lo trae, o nulo
   * @param failure última excepción si ninguna repetición fue válida, o nulo
   * @param <K> tipo de la clave de dimensión */
  private record RepeatedScores<K>(Map<K, Integer> median, String fingerprint, RuntimeException failure,
      List<Map<String, Integer>> repetitions) {

    /** @param failure última excepción del caso
     * @param <K> tipo de la clave de dimensión
     * @return caso sin repeticiones válidas */
    static <K> RepeatedScores<K> failed(RuntimeException failure) {
      return new RepeatedScores<>(null, null, failure, List.of());
    }

    /** Caso reutilizado de la corrida original: no hubo llamadas al proveedor.
     * @param median notas finales del modelo
     * @param repetitions repeticiones guardadas, o nulo si la original no las tiene
     * @param <K> tipo de la clave de dimensión
     * @return caso con sus notas ya guardadas */
    static <K> RepeatedScores<K> reused(Map<K, Integer> median, List<Map<String, Integer>> repetitions) {
      return new RepeatedScores<>(median, null, null, repetitions);
    }

    /** @return true si el caso no tiene ninguna repetición válida */
    boolean failed() {
      return failure != null;
    }
  }

  /** Uso medido de la corrida: llamadas al proveedor y respuestas recibidas,
   * incluidas las que luego fallan al validar el formato, más el reloj del tope
   * de tiempo. El reloj arranca con la primera llamada. */
  private static final class CalibrationUsage {
    /** Reloj que mide el tope de tiempo. */
    private final Clock clock;
    /** Tope de tiempo de la corrida desde la primera llamada. */
    private final Duration budget;
    /** Instante de la primera llamada, o nulo si todavía no se llamó. */
    private Instant startedAt;
    /** Cantidad de llamadas iniciadas al proveedor, falladas o no. */
    private int invocations;
    /** Cantidad de respuestas recibidas del proveedor. */
    private int calls;
    /** Tokens reportados en las respuestas. */
    private long tokens;

    private CalibrationUsage(Clock clockParam, Duration budgetParam) {
      this.clock = clockParam;
      this.budget = budgetParam;
    }

    private void record(CalibrationProviderReply reply) {
      calls++;
      tokens += (long) reply.inputTokens() + reply.outputTokens();
    }

    /** Marca el inicio de una llamada; la primera arranca el reloj del tope. */
    private void startInvocation() {
      if (startedAt == null) {
        startedAt = clock.instant();
      }
      invocations++;
    }

    /** @return true si ya se superó el tope de tiempo desde la primera llamada
     */
    private boolean budgetSpent() {
      return startedAt != null && Duration.between(startedAt, clock.instant()).compareTo(budget) > 0;
    }

    /** @return cantidad de llamadas iniciadas al proveedor */
    private int invocations() {
      return invocations;
    }

    private GatewayBudgetPort.Usage total() {
      return new GatewayBudgetPort.Usage(calls, tokens, CalibrationQuotaReservation.costOf(calls));
    }
  }

}
