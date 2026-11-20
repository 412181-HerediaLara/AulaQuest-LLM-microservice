package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.TeacherKeyCalibrationScope;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationThresholds;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunFundingPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationCaseEvaluator.CaseFailure;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationCaseEvaluator.CaseSlot;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationCaseEvaluator.EvaluationRun;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationCaseEvaluator.RepeatedScores;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationEvaluationPrompts.PromptPackage;
import ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideService;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideContext;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAutoActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationDeviations;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamDimensionOutcome;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ProfileHash;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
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
  /** Activa la corrida propia de un desafío aprobada, para ese desafío; nulo
   * cuando no hay activación automática. */
  private final ChallengeRunActivationService challengeActivation;
  /** Umbrales de calibración (`llm.calibration.verdict`) con los que se decide
   * si la corrida aprueba. */
  private final CalibrationThresholds limits;
  /** Llamadas extra por caso de un equipo completo en el peor caso: 1 de B y 1
   * del árbitro. */
  private static final int TEAM_EXTRA_CALLS = 2;
  /** Tope de tiempo de la corrida desde la primera llamada
   * (`llm.calibration.time-budget-ms`). */
  private final Duration timeBudget;
  /** Evalúa cada caso contra el proveedor, con sus repeticiones. */
  private final CalibrationCaseEvaluator evaluator;
  /** Reloj que mide el tope de tiempo y la duración de la corrida. */
  private final Clock clock;
  /** Quién paga cada corrida, o {@code null}: paga la organización. */
  private CalibrationRunFundingPort funding;
  /** Resuelve cada caso con el equipo completo (A, B y el árbitro). */
  private final CalibrationTeamCases teams;
  /** Guía base de cada corrida; nulo si no está disponible. */
  private BaseGuideService guides;
  /** Efecto del paquete docente (corrida "sin"); nulo cuando no se mide. */
  private CalibrationEffectMeasurer effect;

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
    Objects.requireNonNull(dependencies.repetitions(), "repetitions es obligatorio");
    CalibrationTimingProperties timing =
        Objects.requireNonNull(dependencies.timing(), "timing es obligatorio");
    this.timeBudget = timing.timeBudget();
    this.clock = Objects.requireNonNull(dependencies.clock(), "clock es obligatorio");
    this.quota = new CalibrationQuotaReservation(
        Objects.requireNonNull(dependencies.budget(), "budget es obligatorio"), runsParam,
        this.publisher);
    this.skillsVersions = Optional.of(new CalibrationSkillsVersions(
        Objects.requireNonNull(dependencies.skills(), "skills es obligatorio")));
    this.evaluator = new CalibrationCaseEvaluator(provider, usage, json, policy,
        dependencies.repetitions(), timing.callTimeout());
    this.prompts = new CalibrationEvaluationPrompts(json, policy.transcriptMaxChars());
    this.teams = new CalibrationTeamCases(evaluator, prompts, json, runsParam);
    this.guard = guardParam;
    this.activation = handlers.activation();
    this.challengeActivation = handlers.challengeActivation();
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
        new CalibrationOutcomeHandlers(publisherParam, promotionParam, null, null), guardParam);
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

  /** Libera los hilos de las repeticiones al apagar la aplicación. */
  @jakarta.annotation.PreDestroy
  void shutdown() {
    teams.close();
    evaluator.close();
  }

  /** @param resolverParam B y árbitro asignados al curso */
  @Autowired(required = false)
  void setTeamResolver(CalibrationTeamResolver resolverParam) {
    teams.useResolver(resolverParam);
  }

  /** @param rulesParam reglas del docente congeladas con cada corrida */
  @Autowired(required = false)
  void setTeacherRules(CourseEvaluatorRulesPort rulesParam) {
    teams.useRules(rulesParam);
  }

  /** @param guidesParam guía base congelada con cada corrida */
  @Autowired(required = false)
  void setBaseGuides(BaseGuideService guidesParam) {
    this.guides = guidesParam;
    teams.useGuides(guidesParam);
  }

  /** @param effectParam corrida "sin paquete" que mide el efecto de la calibración */
  @Autowired(required = false)
  void setEffect(CalibrationEffectMeasurer effectParam) {
    this.effect = effectParam;
  }

  /** @param fundingParam quién paga cada corrida (fase 4c) */
  @Autowired(required = false)
  void setFunding(CalibrationRunFundingPort fundingParam) {
    this.funding = fundingParam;
  }

  /** Ejecuta una corrida ya reclamada contra el proveedor asignado.
   * @param runId id de la corrida de calibración a ejecutar */
  public void execute(UUID runId) {
    CalibrationRunExecution execution = null;
    UUID reservationId = null;
    boolean executionCompleted = false;
    Instant runStart = clock.instant();
    var measuredUsage = new CalibrationUsage(clock, timeBudget);
    try {
      execution = runs.loadExecution(runId);
      // Una derivada reutiliza las salidas guardadas de su original; solo los
      // casos no reutilizados llaman al proveedor (y consumen cupo).
      Map<UUID, CalibrationRunExecutionPort.ReusedCase> reused = runs.loadReusedCases(runId);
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
              CalibrationCaseEvaluator.seedOf(execution));

      var teacherRun = teacherFunding(runId, execution, credential);
      // Los umbrales son una precondición para poder juzgar la corrida. Resolverlos
      // antes de reservar o invocar evita gastar en una corrida sin veredicto.
      var thresholds = thresholdsOf(execution);
      // La cuota se reserva por llamadas: cada caso se invoca `repetitions`
      // veces. Sin llamadas (corrección o re-veredicto) no hay que reservar.
      // La paga el docente con su key: no consume la cuota de la organización.
      // K7: cada caso puede llamar a A hasta el máximo de su regla, a B una vez y al
      // árbitro una vez; se reserva el peor caso y se liquida lo que se usó.
      CalibrationTeam team = teams.teamOf(execution);
      int callsPerCase = evaluator.maxCalls() + (team.complete() ? TEAM_EXTRA_CALLS : 0);
      // La corrida "sin paquete" duplica las llamadas: se reserva la cuota
      // para ella, salvo los casos con respuesta "sin" ya guardada.
      var effectPlan = effectPlanOf(runId, execution, settings, team, callsPerCase);
      int calls = (execution.content().cases().size() - reusedCount(execution, reused)) * callsPerCase
          + effectPlan.pendingCalls();
      if (quota != null && calls > 0 && teacherRun == null) {
        CalibrationQuotaReservation.Attempt attempt = quota.reserve(runId, execution.courseId(), calls);
        if (!attempt.proceed()) {
          return;
        }
        reservationId = attempt.reservationId();
      }

      var evaluationRun = new EvaluationRun(execution, credential, settings, measuredUsage, teacherRun);
      boolean passed = executeRubric(runId, evaluationRun, thresholds, reused, team, effectPlan);
      executionCompleted = true;
      // El gasto ya ocurrió: se liquida antes de promover, así una promoción
      // que falla no deja la reserva tomada ni el consumo sin registrar. Una
      // liquidación que falla tampoco impide promover al modelo aprobado.
      RuntimeException billingFailure = consumeReservation(reservationId, measuredUsage);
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
        runId, Duration.between(runStart, clock.instant()).toMillis(), measuredUsage.invocationCount(), cases);
  }

  // Liquida la reserva, si hay; devuelve la falla sin lanzarla.
  private RuntimeException consumeReservation(UUID reservationId, CalibrationUsage measuredUsage) {
    if (reservationId == null) {
      return null;
    }
    try {
      quota.consume(reservationId, measuredUsage.total());
      return null;
    } catch (RuntimeException failure) {
      return failure;
    }
  }

  // Si la paga la key de un docente, devuelve esa key para sus llamadas.
  private TeacherKeyCalibrationScope.Run teacherFunding(UUID runId, CalibrationRunExecution execution,
      CalibrationCredential credential) {
    var paid = funding == null ? Optional.<CalibrationRunFundingPort.TeacherFunding>empty()
        : funding.teacherFunding(runId);
    return paid.map(found -> new TeacherKeyCalibrationScope.Run(execution.courseId(),
        credential.identity().id(), found.owner())).orElse(null);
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

  /** Un caso evaluado: sus notas y, con equipo, lo que leyó cada miembro.
   * @param repeated notas del caso, o el caso fallido
   * @param outcomes resultado del equipo por dimensión; vacío sin equipo
   * @param prompts lo que leyó el equipo, o nulo sin equipo
   * @param <K> tipo de la clave de dimensión */
  private record CaseResult<K>(RepeatedScores<K> repeated, List<TeamDimensionOutcome> outcomes,
      CalibrationRunExecutionPort.TeamPrompts prompts) {
    /** Sin el registro de prompts del equipo.
     * @param repeatedParam notas del caso
     * @param outcomesParam resultado del equipo por dimensión */
    CaseResult(RepeatedScores<K> repeatedParam, List<TeamDimensionOutcome> outcomesParam) {
      this(repeatedParam, outcomesParam, null);
    }

    /** @return el caso como evaluado sin el paquete, para medir el efecto */
    CalibrationEffectMeasurer.Without withoutPackage() {
      return CalibrationEffectMeasurer.Without.of(repeated, outcomes);
    }
  }

  private boolean executeRubric(
      UUID runId,
      EvaluationRun run,
      CalibrationMetrics.Thresholds thresholds,
      Map<UUID, CalibrationRunExecutionPort.ReusedCase> reused,
      CalibrationTeam team,
      CalibrationEffectMeasurer.Plan effectPlan)
      throws com.fasterxml.jackson.core.JsonProcessingException {
    String kind = run.execution().content().rubricKind();
    if (kind == null || "DEFAULT_INSTITUTIONAL".equalsIgnoreCase(kind)) {
      return executeStandardRubric(runId, run, thresholds, reused, team, effectPlan);
    }
    return executeModularRubric(runId, run, thresholds, reused, team, effectPlan);
  }

  // Guarda con el caso lo que leyó el equipo; devuelve si el caso quedó en duda.
  private boolean saveTeam(UUID runId, CalibrationCase item, CaseResult<?> result)
      throws com.fasterxml.jackson.core.JsonProcessingException {
    return teams.save(runId, item, result.outcomes());
  }

  private void recordInference(UUID runId, EvaluationRun run, String fingerprint, CalibrationTeam team,
      int doubtfulCases) throws com.fasterxml.jackson.core.JsonProcessingException {
    runs.recordInference(runId, teams.policyJson(run, team, doubtfulCases), fingerprint);
  }

  // Usa umbrales fijos y conserva respuestas para conciliar el consumo.
  private boolean executeStandardRubric(
      UUID runId,
      EvaluationRun run,
      CalibrationMetrics.Thresholds thresholds,
      Map<UUID, CalibrationRunExecutionPort.ReusedCase> reused,
      CalibrationTeam team,
      CalibrationEffectMeasurer.Plan effectPlan)
      throws com.fasterxml.jackson.core.JsonProcessingException {
    CalibrationRunExecution execution = run.execution();
    int total = execution.content().cases().size();
    int completed = 0;
    String fingerprint = null;
    List<CalibrationMetrics.CaseScores> all = new ArrayList<>();
    List<CaseFailure> failed = new ArrayList<>();
    java.util.Set<Integer> doubtful = new java.util.TreeSet<>();
    ModularProfile profile = modularProfile(runId, execution);
    var cases = execution.content().cases();
    var results = evaluator.<CaseResult<Dimension>>startCases(total, index -> standardScores(
        slotOf(runId, index + 1, total), run, cases.get(index), profile, reused.get(cases.get(index).id()), team,
        PromptPackage.of(true)));
    try {
      for (var item : cases) {
        CaseSlot slot = slotOf(runId, completed + 1, total);
        CaseResult<Dimension> result = results.await(completed);
        teams.savePrompts(runId, item, completed == 0, result.prompts());
        RepeatedScores<Dimension> repeated = result.repeated();
        if (repeated.failed()) {
          failed.add(CalibrationCaseEvaluator.caseFailed(slot, repeated.failure()));
        } else {
          fingerprint = repeated.fingerprint() == null ? fingerprint : repeated.fingerprint();
          Map<Dimension, Integer> model = repeated.median();
          runs.saveCase(runId, item, model, execution.scoring().weights(), repeated.repetitions());
          if (saveTeam(runId, item, result)) {
            doubtful.add(completed + 1);
          }
          all.add(new CalibrationMetrics.CaseScores(item.humanScores(), model));
        }
        runs.progress(runId, ++completed * PROGRESS_SCALE / total);
      }
    } finally {
      results.cancel();
    }
    CalibrationCaseEvaluator.failIfCasesUnresolved(total, failed);
    var metrics = CalibrationMetrics.assess(
        all, execution.scoring().weights(), thresholds, execution.scoring().anchorScores(), doubtful);
    recordInference(runId, run, fingerprint, team, doubtful.size());
    measureEffect(runId, new CalibrationEffectMeasurer.Request(execution, thresholds, true, effectPlan,
        new CalibrationEffectMeasurer.Side(all.stream().map(item -> named(item.humanScores())).toList(),
            all.stream().map(item -> named(item.modelScores())).toList(), doubtful),
        index -> {
          var base = standardScores(slotOf(runId, index + 1, total), run, cases.get(index), profile, null, team,
              PromptPackage.of(false));
          return base.withoutPackage();
        }));
    boolean outdated = skillsChanged(runId, execution);
    closeCourseRun(runId, execution, metrics, CalibrationDeviations.maxPerDimension(all), outdated);
    recordVerdict(
        runId,
        execution.run().deployment().modelId(),
        metrics,
        thresholds,
        all.stream().map(item -> named(item.humanScores())).toList(),
        all.stream().map(item -> named(item.modelScores())).toList());
    return metrics.passed() && !outdated;
  }

  // Plan de la corrida "sin paquete"; sin medidor o sin poder armarlo, la
  // calibración corre sin ella.
  private CalibrationEffectMeasurer.Plan effectPlanOf(UUID runId, CalibrationRunExecution execution,
      CalibrationInferencePolicy.EffectiveSettings settings, CalibrationTeam team, int callsPerCase) {
    return CalibrationEffectMeasurer.planOrNone(effect, runId, execution, settings, team, callsPerCase);
  }

  // Mide el efecto del paquete: evalúa los casos sin él y compara.
  private void measureEffect(UUID runId, CalibrationEffectMeasurer.Request request) {
    if (effect != null) {
      effect.measureAndStore(runId, evaluator, request);
    }
  }

  private static CaseSlot slotOf(UUID runId, int caseNumber, int total) {
    return new CaseSlot(runId, caseNumber, total);
  }

  private CaseResult<Dimension> standardScores(CaseSlot slot, EvaluationRun run, CalibrationCase item,
      ModularProfile profile, CalibrationRunExecutionPort.ReusedCase reusedCase, CalibrationTeam team,
      PromptPackage promptPackage) {
    if (reusedCase != null) {
      return new CaseResult<>(RepeatedScores.reused(dimensionScores(reusedCase.median()),
          reusedCase.repetitions()), teams.read(reusedCase.team()));
    }
    CalibrationRunExecution execution = run.execution();
    if (team.complete()) {
      List<String> keys = java.util.Arrays.stream(Dimension.values()).map(Dimension::name).toList();
      var resolved = teams.resolve(slot, run, item,
          new CalibrationTeamCases.ProfileInputs(profile.skills(), profile.effective(), keys, profile.guide()), team,
          named(item.humanScores()), promptPackage);
      RepeatedScores<String> repeated = resolved.repeated();
      return new CaseResult<>(repeated.failed() ? RepeatedScores.<Dimension>failed(repeated.failure())
          : new RepeatedScores<>(dimensionScores(repeated.median()), repeated.fingerprint(), null,
              repeated.repetitions()), resolved.outcomes(), resolved.prompts());
    }
    String prompt = prompts.prompt(execution.content().rubric(), item, execution.content().userPrompt(),
        profile.skills(), profile.effective(), promptPackage, profile.guide());
    return new CaseResult<>(evaluator.repeatCase(slot, run, prompt, text -> parseScores(text, profile.hash())),
        List.of());
  }


  /** Perfil con el que se evalúa una corrida modular.
   * @param skills skills activas de la corrida; vacío si hay perfil compilado
   * @param effective contenido canónico del perfil compilado, o nulo
   * @param hash hash del perfil con el que se valida la respuesta
   * @param guide guía base congelada con la corrida */
  private record ModularProfile(List<CalibrationEvaluatorSkill> skills, String effective, String hash,
      BaseGuideContext guide) { }

  // Usa umbrales fijos y conserva respuestas para conciliar el consumo.
  private boolean executeModularRubric(
      UUID runId,
      EvaluationRun run,
      CalibrationMetrics.Thresholds thresholds,
      Map<UUID, CalibrationRunExecutionPort.ReusedCase> reused,
      CalibrationTeam team,
      CalibrationEffectMeasurer.Plan effectPlan)
      throws com.fasterxml.jackson.core.JsonProcessingException {
    CalibrationRunExecution execution = run.execution();
    int total = execution.content().cases().size();
    int completed = 0;
    String fingerprint = null;
    ModularProfile profile = modularProfile(runId, execution);
    List<Map<String, Integer>> allHuman = new ArrayList<>();
    List<Map<String, Integer>> allModel = new ArrayList<>();
    List<CaseFailure> failed = new ArrayList<>();
    java.util.Set<Integer> doubtful = new java.util.TreeSet<>();
    var cases = execution.content().cases();
    var results = evaluator.<CaseResult<String>>startCases(total, index -> modularScores(
        slotOf(runId, index + 1, total), run, cases.get(index), profile, reused.get(cases.get(index).id()), team,
        PromptPackage.of(true)));
    try {
      for (var item : cases) {
        CaseSlot slot = slotOf(runId, completed + 1, total);
        CaseResult<String> result = results.await(completed);
        teams.savePrompts(runId, item, completed == 0, result.prompts());
        RepeatedScores<String> repeated = result.repeated();
        if (repeated.failed()) {
          failed.add(CalibrationCaseEvaluator.caseFailed(slot, repeated.failure()));
        } else {
          fingerprint = repeated.fingerprint() == null ? fingerprint : repeated.fingerprint();
          Map<String, Integer> dynamicScores = repeated.median();
          runs.saveCaseModular(runId, item, dynamicScores, execution.scoring().dynamicWeights(),
              repeated.repetitions());
          if (saveTeam(runId, item, result)) {
            doubtful.add(completed + 1);
          }
          allHuman.add(item.dynamicHumanScores());
          allModel.add(dynamicScores);
        }
        runs.progress(runId, ++completed * PROGRESS_SCALE / total);
      }
    } finally {
      results.cancel();
    }
    CalibrationCaseEvaluator.failIfCasesUnresolved(total, failed);
    var metrics = CalibrationMetrics.assessDynamic(
        new CalibrationMetrics.DynamicCases(allHuman, allModel, doubtful),
        execution.scoring().dynamicWeights(), thresholds, execution.scoring().anchorScores());
    recordInference(runId, run, fingerprint, team, doubtful.size());
    measureEffect(runId, new CalibrationEffectMeasurer.Request(execution, thresholds, false, effectPlan,
        new CalibrationEffectMeasurer.Side(allHuman, allModel, doubtful),
        index -> {
          var base = modularScores(slotOf(runId, index + 1, total), run, cases.get(index), profile, null, team,
              PromptPackage.of(false));
          return base.withoutPackage();
        }));
    boolean outdated = skillsChanged(runId, execution);
    closeCourseRun(runId, execution, metrics, CalibrationDeviations.maxPerDimension(allHuman, allModel), outdated);
    recordVerdict(runId, execution.run().deployment().modelId(), metrics,
        thresholds, allHuman, allModel);
    return metrics.passed() && !outdated;
  }

  private ModularProfile modularProfile(UUID runId, CalibrationRunExecution execution) {
    CalibrationRunExecution.EffectiveProfile compiledProfile =
        runs.loadEffectiveProfile(runId).orElse(null);
    String effectiveProfile = compiledProfile == null ? null : compiledProfile.canonicalContent();
    String profileHash = compiledProfile == null ? profileHash(execution) : compiledProfile.profileHash();
    List<CalibrationEvaluatorSkill> activeSkills = compiledProfile != null || execution.courseId() == null
        ? List.of()
        : skillsVersions.map(versions -> versions.beginRun(runId, execution.courseId()))
            .orElseGet(List::of);
    BaseGuideContext guide = guides == null || execution.courseId() == null ? BaseGuideContext.NONE
        : guides.forRun(runId);
    return new ModularProfile(activeSkills, effectiveProfile, profileHash, guide);
  }

  private CaseResult<String> modularScores(CaseSlot slot, EvaluationRun run, CalibrationCase item,
      ModularProfile profile, CalibrationRunExecutionPort.ReusedCase reusedCase, CalibrationTeam team,
      PromptPackage promptPackage) {
    if (reusedCase != null) {
      return new CaseResult<>(RepeatedScores.reused(reusedCase.median(), reusedCase.repetitions()),
          teams.read(reusedCase.team()));
    }
    CalibrationRunExecution execution = run.execution();
    if (team.complete()) {
      var resolved = teams.resolve(slot, run, item, new CalibrationTeamCases.ProfileInputs(profile.skills(),
          profile.effective(), execution.content().dimensionKeys(), profile.guide()), team, item.dynamicHumanScores(),
          promptPackage);
      return new CaseResult<>(resolved.repeated(), resolved.outcomes(), resolved.prompts());
    }
    String prompt = prompts.promptModular(execution.content().rubric(), item, profile.skills(),
        execution.content().userPrompt(), profile.effective(), promptPackage, profile.guide());
    return new CaseResult<>(evaluator.repeatCase(slot, run, prompt,
        text -> parseScoresModular(text, execution.content().dimensionKeys(), profile.hash())), List.of());
  }

  // Si las skills cambiaron mientras corría, el resultado se guarda pero no se
  // anuncia: Cursos habilitaría IA con una corrida que ya no se puede activar.
  // La corrida no expira: queda marcada como desactualizada (skills_outdated
  // en la lectura del curso) y el docente recalibra desde su borrador.
  private void closeCourseRun(UUID runId, CalibrationRunExecution execution, CalibrationMetrics.Result metrics,
      Map<String, BigDecimal> deviations, boolean outdated) {
    if (outdated) {
      runs.finish(runId, metrics.passed(), metrics.maeFinal(), metrics.maxIndividualError());
      LOG.warn("Las skills del curso {} cambiaron durante la calibración {}: no se anuncia, hay que recalibrar",
          execution.courseId(), runId);
    } else {
      publisher.completeAndPublish(runId, execution.courseId(), metrics, deviations);
    }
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
    String detail = metrics.levels() != null
        ? CalibrationVerdict.explainLevels(modelId, metrics, thresholds.levels())
        : CalibrationVerdict.explain(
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

  private static Map<String, Integer> named(Map<Dimension, Integer> scores) {
    var byName = new java.util.LinkedHashMap<String, Integer>();
    scores.forEach((dimension, score) -> byName.put(dimension.name(), score));
    return byName;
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

  /** Activa sola la corrida aprobada: la de curso, para el curso; la de un
   * desafío, solo para ese desafío (nunca reemplaza la del curso). Si falla
   * queda aprobada y el docente puede activarla a mano.
   * @param runId corrida que terminó
   * @param execution datos de la corrida
   * @param passed true si aprobó (descontada la desactualización por skills) */
  private void activateCoursePassed(UUID runId, CalibrationRunExecution execution, boolean passed) {
    if (!passed || activation == null || execution.courseId() == null
        || STAGE_PLATFORM.equals(execution.run().identity().stage())) {
      return;
    }
    try {
      if (challengeActivation != null && challengeActivation.handles(execution.courseId(), runId)) {
        challengeActivation.activateApproved(execution.courseId(), runId);
        return;
      }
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
}
