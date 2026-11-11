package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.TeacherKeyCalibrationScope;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunFundingPort;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationDeviations;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ProfileHash;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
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
  /** Timeout de cada invocación al proveedor, en segundos. */
  private static final int EVALUATION_TIMEOUT_SECONDS = 90;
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
  /** Cierra la corrida y publica su resultado PAR-14 en el outbox. */
  private final CalibrationResultPublisher publisher;
  /** Asigna EVALUATOR al modelo que aprueba la calibración institucional. */
  private final CalibratedEvaluatorPromotion promotion;
  /** Guarda de disponibilidad de IA por cohorte (#prob-curso-sin-ia-sin-llm). */
  private final CourseAiGuard guard;
  /** Umbrales de PAR-14 con los que se decide si la corrida aprueba. */
  private final Par14Thresholds limits;
  /** Quién paga cada corrida, o {@code null}: paga la organización. */
  private CalibrationRunFundingPort funding;
  /** Pagador de la corrida en curso, para las llamadas de {@code invokeCase}. */
  private final ThreadLocal<TeacherKeyCalibrationScope.Run> teacherRun = new ThreadLocal<>();

  @Autowired
  RealCalibrationExecutor(
      CalibrationRunExecutionPort runsParam,
      CalibrationCredentialPort usageParam,
      CalibrationProviderPort providerParam,
      CalibrationExecutorDependencies dependenciesParam,
      CalibrationResultPublisher publisherParam,
      CalibratedEvaluatorPromotion promotionParam,
      CourseAiGuard guardParam) {
    this.promotion = Objects.requireNonNull(promotionParam, "promotion es obligatorio");
    this.runs = Objects.requireNonNull(runsParam, "runs es obligatorio");
    this.usage = Objects.requireNonNull(usageParam, "usage es obligatorio");
    this.provider = Objects.requireNonNull(providerParam, "provider es obligatorio");
    this.publisher = Objects.requireNonNull(publisherParam, "publisher es obligatorio");
    CalibrationExecutorDependencies dependencies =
        Objects.requireNonNull(dependenciesParam, "dependencies es obligatorio");
    this.limits = Objects.requireNonNull(dependencies.limits(), "limits es obligatorio");
    this.json = Objects.requireNonNull(dependencies.json(), "json es obligatorio");
    this.policy = Objects.requireNonNull(dependencies.policy(), "policy es obligatorio");
    this.quota = new CalibrationQuotaReservation(
        Objects.requireNonNull(dependencies.budget(), "budget es obligatorio"), runsParam,
        this.publisher);
    this.skillsVersions = Optional.of(new CalibrationSkillsVersions(
        Objects.requireNonNull(dependencies.skills(), "skills es obligatorio")));
    this.prompts = new CalibrationEvaluationPrompts(json);
    this.guard = guardParam;
  }

  RealCalibrationExecutor(
      CalibrationRunExecutionPort runsParam,
      CalibrationCredentialPort usageParam,
      CalibrationProviderPort providerParam,
      CalibrationExecutorDependencies dependenciesParam,
      CalibrationResultPublisher publisherParam,
      CalibratedEvaluatorPromotion promotionParam) {
    this(runsParam, usageParam, providerParam, dependenciesParam, publisherParam,
        promotionParam, null);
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
    var measuredUsage = new CalibrationUsage();
    try {
      execution = runs.loadExecution(runId);
      if (execution.content().cases().isEmpty()) {
        throw new IllegalStateException("El Golden Set publicado no contiene casos");
      }
      if (execution.courseId() != null && guard != null) {
        CalibrationPermission permission = guard.calibrationPermission(execution.courseId());
        if (permission != CalibrationPermission.ALLOWED) {
          failForPermission(runId, execution.courseId(), permission);
          runs.refreshStability(runId);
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
              execution.inference().seed() == null ? 0L : execution.inference().seed());

      boolean paidByTeacher = bindTeacherFunding(runId, execution, credential);
      // PAR-14 es una precondición para poder juzgar la corrida. Resolverlo
      // antes de reservar o invocar evita gastar en una corrida sin veredicto.
      var thresholds = thresholdsOf(execution);
      // La paga el docente con su key: no consume la cuota de la organización.
      if (quota != null && !paidByTeacher) {
        CalibrationQuotaReservation.Attempt attempt = quota.reserve(runId, execution.courseId(), execution.content().cases().size());
        if (!attempt.proceed()) {
          return;
        }
        reservationId = attempt.reservationId();
      }

      boolean passed = executeRubric(runId, execution, credential, settings, thresholds, measuredUsage);
      executionCompleted = true;
      // El gasto ya ocurrió: se liquida antes de promover, así una promoción
      // que falla no deja la reserva tomada ni el consumo sin registrar. Una
      // liquidación que falla tampoco impide promover al modelo aprobado.
      RuntimeException billingFailure = consumeReservation(reservationId, measuredUsage);
      settlePlatformOutcome(execution, passed);
      if (billingFailure != null) {
        throw billingFailure;
      }
    } catch (Exception failure) {
      handleFailure(runId, execution, reservationId, executionCompleted, measuredUsage, failure);
    } finally {
      teacherRun.remove();
    }
  }

  // Liquida la reserva tomada, si hay; devuelve la falla sin lanzarla para que la promoción siga.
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

  // Si la paga la key de un docente, deja esa key admitida para sus llamadas.
  private boolean bindTeacherFunding(UUID runId, CalibrationRunExecution execution,
      CalibrationCredential credential) {
    var paid = funding == null ? Optional.<CalibrationRunFundingPort.TeacherFunding>empty()
        : funding.teacherFunding(runId);
    paid.ifPresent(found -> teacherRun.set(new TeacherKeyCalibrationScope.Run(execution.courseId(),
        credential.identity().id(), found.owner())));
    return paid.isPresent();
  }

  /** Cierra la corrida con el código que corresponde al permiso informado por Cursos.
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
    runs.refreshStability(runId);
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
      CalibrationUsage measuredUsage)
      throws com.fasterxml.jackson.core.JsonProcessingException {
    if (execution.content().rubricKind() == null
        || "DEFAULT_INSTITUTIONAL".equalsIgnoreCase(execution.content().rubricKind())) {
      return executeStandardRubric(runId, execution, credential, settings, thresholds, measuredUsage);
    }
    return executeModularRubric(runId, execution, credential, settings, thresholds, measuredUsage);
  }

  // Usa umbrales fijos y conserva respuestas para conciliar el consumo.
  private boolean executeStandardRubric(
      UUID runId,
      CalibrationRunExecution execution,
      CalibrationCredential credential,
      CalibrationInferencePolicy.EffectiveSettings settings,
      CalibrationMetrics.Thresholds thresholds,
      CalibrationUsage measuredUsage)
      throws com.fasterxml.jackson.core.JsonProcessingException {
    int total = execution.content().cases().size();
    int completed = 0;
    String fingerprint = null;
    List<CalibrationMetrics.CaseScores> all = new ArrayList<>();
    String profileHash = profileHash(execution);
    for (var item : execution.content().cases()) {
      var reply = invokeCase(execution, credential,
          prompts.prompt(execution.content().rubric(), item, execution.content().userPrompt()),
          settings);
      measuredUsage.record(reply);
      Map<Dimension, Integer> model;
      try {
        model = reply.parsed(() -> parseScores(reply.text(), profileHash));
      } catch (IllegalArgumentException invalid) {
        throw malformed(runId, completed + 1, total, reply.text(), invalid);
      }
      if (reply.providerFingerprint() != null) {
        fingerprint = reply.providerFingerprint();
      }
      runs.saveCase(runId, item, model, execution.scoring().weights());
      usage.recordUsage(
          execution.run().deployment().id(), "EVALUATION", reply.inputTokens(), reply.outputTokens());
      all.add(new CalibrationMetrics.CaseScores(item.humanScores(), model));
      runs.progress(runId, ++completed * PROGRESS_SCALE / total);
    }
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
    runs.refreshStability(runId);
    return metrics.passed();
  }

  private CalibrationProviderReply invokeCase(
      CalibrationRunExecution execution,
      CalibrationCredential credential,
      String prompt,
      CalibrationInferencePolicy.EffectiveSettings settings) {
    Supplier<CalibrationProviderReply> call = () -> AiCallScope.with(
        new AiCallAttribution(AiCallDomain.PLATFORM, execution.courseId(), null), () -> provider.invoke(
        execution.run().deployment().id(),
        credential,
        new CalibrationProviderInvocation(execution.run().deployment().modelId(), prompt,
            settings.settings(), Duration.ofSeconds(EVALUATION_TIMEOUT_SECONDS))));
    var paidByTeacher = teacherRun.get();
    // C13: la key del docente se admite solo para las llamadas de esta corrida.
    return paidByTeacher == null ? call.get() : TeacherKeyCalibrationScope.with(paidByTeacher, call);
  }

  // Usa umbrales fijos y conserva respuestas para conciliar el consumo.
  private boolean executeModularRubric(
      UUID runId,
      CalibrationRunExecution execution,
      CalibrationCredential credential,
      CalibrationInferencePolicy.EffectiveSettings settings,
      CalibrationMetrics.Thresholds thresholds,
      CalibrationUsage measuredUsage)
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
    for (var item : execution.content().cases()) {
      String prompt =
          promptModular(execution.content().rubric(), item, activeSkills, execution.content().userPrompt(),
              effectiveProfile);
      var reply = invokeCase(execution, credential, prompt, settings);
      measuredUsage.record(reply);
      Map<String, Integer> dynamicScores;
      try {
        dynamicScores = reply.parsed(() -> parseScoresModular(reply.text(), execution.content().dimensionKeys(), profileHash));
      } catch (IllegalArgumentException invalid) {
        throw malformed(runId, completed + 1, total, reply.text(), invalid);
      }
      if (reply.providerFingerprint() != null) {
        fingerprint = reply.providerFingerprint();
      }
      runs.saveCaseModular(runId, item, dynamicScores, execution.scoring().dynamicWeights());
      usage.recordUsage(
          execution.run().deployment().id(), "EVALUATION", reply.inputTokens(), reply.outputTokens());
      allHuman.add(item.dynamicHumanScores());
      allModel.add(dynamicScores);
      runs.progress(runId, ++completed * PROGRESS_SCALE / total);
    }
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
    runs.refreshStability(runId);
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
            CalibrationVerdict.worst(human, model),
            thresholds);
    if (detail != null) {
      runs.recordVerdict(runId, CalibrationVerdict.CODE, detail);
    }
  }

  private static String modelIdOf(CalibrationRunExecution execution) {
    return execution == null ? null : execution.run().deployment().modelId();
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

  /**
   * PAR-14 de una corrida: la institucional no tiene curso y lee el de su
   *     organización; las demás lo leen de la organización dueña de su
   *     curso.
   * @param execution corrida ya ejecutada
   * @return los umbrales con los que se juzga la corrida
   */
  private CalibrationMetrics.Thresholds thresholdsOf(CalibrationRunExecution execution) {
    return STAGE_PLATFORM.equals(execution.run().identity().stage())
        ? limits.forInstitutionalRun()
        : limits.forRun(execution.courseId());
  }

  /** T-658: una corrida institucional aprobada pasa a ser el modelo de
   * EVALUATOR; desaprobada, sale del target de calibración.
   * @param execution corrida ya ejecutada
   * @param passed true si la corrida pasó los umbrales de PAR-14 */
  private void settlePlatformOutcome(CalibrationRunExecution execution, boolean passed) {
    if (STAGE_PLATFORM.equals(execution.run().identity().stage())) {
      if (passed) {
        promotion.promote(execution.run().deployment().id(), execution.run().identity().id());
      } else {
        usage.excludeFromCalibrationTarget(execution.run().deployment().id());
      }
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
   * @throws IllegalArgumentException si la respuesta no cumple el formato requerido */
  Map<String, Integer> parseScoresModular(
      String value, List<String> dimensionKeys, String profileHash) {
    return profileHash == null
        ? prompts.parseScoresModular(value, dimensionKeys)
        : prompts.parseScoresModularWithServerHash(value, dimensionKeys, profileHash);
  }

  /** Respuestas recibidas, incluidas las que luego fallan al validar el formato. */
  private static final class CalibrationUsage {
    /** Cantidad de respuestas recibidas del proveedor. */
    private int calls;
    /** Tokens reportados en las respuestas. */
    private long tokens;

    private void record(CalibrationProviderReply reply) {
      calls++;
      tokens += (long) reply.inputTokens() + reply.outputTokens();
    }

    private GatewayBudgetPort.Usage total() {
      return new GatewayBudgetPort.Usage(calls, tokens, CalibrationQuotaReservation.costOf(calls));
    }
  }

}
