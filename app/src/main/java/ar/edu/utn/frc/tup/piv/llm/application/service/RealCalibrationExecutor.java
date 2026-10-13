package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderInvocationGateway;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository.EvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
  /** Repositorio de corridas de calibración. */
  private final CalibrationRunRepository runs;
  /** Repositorio de credenciales de proveedor, para uso/activación de
   * deployments. */
  private final ProviderCredentialRepository usage;
  /** Gateway interno que invoca al proveedor concreto (M1, sin SDKs de proveedor
   * acá). */
  private final ProviderInvocationGateway gateway;
  /** Registro de proveedores, para resolver capacidades del descriptor. */
  private final ProviderRegistry registry;
  /** Mapper Jackson usado para parsear la respuesta del evaluador y auditar
   * settings. */
  private final ObjectMapper json;
  /** Política de settings de inferencia, capability-driven. */
  private final CalibrationInferencePolicy policy;
  /** Repositorio de habilidades técnicas activas por curso (rúbricas modulares). */
  private final Optional<CalibrationSkillsVersions> skillsVersions;
  /** Prompts de evaluación y parseo de la respuesta del proveedor. */
  private final CalibrationEvaluationPrompts prompts;

  /** Gateway de invocación y registro de proveedores: siempre se usan juntos
   * para invocar y resolver capacidades.
   * @param gateway gateway interno de invocación al proveedor
   * @param registry registro de proveedores */
  public record ProviderAccess(ProviderInvocationGateway gateway, ProviderRegistry registry) { }

  /** @param runsParam repositorio de corridas de calibración
   * @param usageParam repositorio de credenciales de proveedor
   * @param providerAccess gateway de invocación y registro de proveedores
   * @param jsonParam mapper Jackson
   * @param policyParam política de settings de inferencia
   * @param skillRepositoryParam repositorio de habilidades técnicas */
  @org.springframework.beans.factory.annotation.Autowired
  public RealCalibrationExecutor(
      CalibrationRunRepository runsParam,
      ProviderCredentialRepository usageParam,
      ProviderAccess providerAccess,
      ObjectMapper jsonParam,
      CalibrationInferencePolicy policyParam,
      EvaluatorSkillRepository skillRepositoryParam) {
    this.runs = runsParam;
    this.usage = usageParam;
    this.gateway = providerAccess.gateway();
    this.registry = providerAccess.registry();
    this.json = jsonParam;
    this.policy = policyParam;
    this.skillsVersions =
        Optional.ofNullable(skillRepositoryParam).map(CalibrationSkillsVersions::new);
    this.prompts = new CalibrationEvaluationPrompts(jsonParam);
  }

  /** @param runsParam repositorio de corridas
   * @param usageParam repositorio de credenciales y uso
   * @param gatewayParam acceso a proveedores
   * @param registryParam registro de proveedores
   * @param jsonParam serializador JSON
   * @param policyParam política de inferencia */
  public RealCalibrationExecutor(
      CalibrationRunRepository runsParam,
      ProviderCredentialRepository usageParam,
      ProviderInvocationGateway gatewayParam,
      ProviderRegistry registryParam,
      ObjectMapper jsonParam,
      CalibrationInferencePolicy policyParam) {
    this(
        runsParam,
        usageParam,
        new ProviderAccess(gatewayParam, registryParam),
        jsonParam,
        policyParam,
        null);
  }

  /** Ejecuta una corrida ya reclamada contra el proveedor asignado.
   * @param runId id de la corrida de calibración a ejecutar */
  public void execute(UUID runId) {
    CalibrationRunRepository.Execution execution = null;
    try {
      execution = runs.execution(runId);
      var credential =
          usage
              .get(execution.deployment().credentialId())
              .filter(value -> "ACTIVE".equals(value.state()))
              .orElseThrow(
                  () -> new IllegalStateException("La credencial del deployment no está activa"));
      var settings =
          policy.resolve(
              registry.required(execution.deployment().providerKey()).descriptor().capabilities(),
              execution.seed() == null ? 0L : execution.seed());

      boolean passed =
          "DEFAULT_INSTITUTIONAL".equalsIgnoreCase(execution.rubricKind())
                  || execution.rubricKind() == null
              ? executeStandardRubric(runId, execution, credential, settings)
              : executeModularRubric(runId, execution, credential, settings);
      settlePlatformOutcome(execution, passed);
    } catch (Exception failure) {
      LOG.error("Calibration failed for run {}", runId, failure);
      var diagnostic = diagnostic(failure);
      runs.fail(runId, diagnostic.code(), diagnostic.detail());
      runs.refreshStability(runId);
      if (execution != null && STAGE_PLATFORM.equals(execution.run().stage())) {
        usage.excludeFromCalibrationTarget(execution.deployment().id());
      }
    }
  }

  /** Ejecuta y registra la evaluación de una rúbrica estándar.
   * @param runId corrida en curso
   * @param execution datos de ejecución
   * @param credential credencial activa
   * @param settings configuración de inferencia
   * @return si la corrida supera los umbrales */
  private boolean executeStandardRubric(
      UUID runId,
      CalibrationRunRepository.Execution execution,
      ProviderCredentialRepository.Credential credential,
      CalibrationInferencePolicy.EffectiveSettings settings)
      throws com.fasterxml.jackson.core.JsonProcessingException {
    int total = execution.cases().size();
    int completed = 0;
    String fingerprint = null;
    List<CalibrationMetrics.CaseScores> all = new ArrayList<>();
    for (var item : execution.cases()) {
      var reply =
          gateway.invoke(
              credential,
              execution.deployment().modelId(),
              prompt(execution.rubric(), item),
              settings.settings(),
              Duration.ofSeconds(EVALUATION_TIMEOUT_SECONDS));
      Map<Dimension, Integer> model = parseScores(reply.text());
      if (reply.providerFingerprint() != null) {
        fingerprint = reply.providerFingerprint();
      }
      runs.saveCase(runId, item, model, execution.weights());
      usage.recordUsage(
          execution.deployment().id(), "EVALUATION", reply.inputTokens(), reply.outputTokens());
      all.add(new CalibrationMetrics.CaseScores(item.humanScores(), model));
      runs.progress(runId, ++completed * PROGRESS_SCALE / total);
    }
    var metrics = CalibrationMetrics.assess(all, execution.weights());
    runs.recordInference(runId, json.writeValueAsString(settings.auditView()), fingerprint);
    runs.finish(runId, metrics.passed(), metrics.maeFinal(), metrics.maxIndividualError());
    runs.refreshStability(runId);
    return metrics.passed();
  }

  /** Ejecuta y registra la evaluación de una rúbrica modular.
   * @param runId corrida en curso
   * @param execution datos de ejecución
   * @param credential credencial activa
   * @param settings configuración de inferencia
   * @return si la corrida supera los umbrales */
  private boolean executeModularRubric(
      UUID runId,
      CalibrationRunRepository.Execution execution,
      ProviderCredentialRepository.Credential credential,
      CalibrationInferencePolicy.EffectiveSettings settings)
      throws com.fasterxml.jackson.core.JsonProcessingException {
    int total = execution.cases().size();
    int completed = 0;
    String fingerprint = null;
    var activeSkills =
        execution.courseId() == null
            ? List.<EvaluatorSkill>of()
            : skillsVersions
                .map(versions -> versions.beginRun(runId, execution.courseId()))
                .orElseGet(List::<EvaluatorSkill>of);
    List<Map<String, Integer>> allHuman = new ArrayList<>();
    List<Map<String, Integer>> allModel = new ArrayList<>();
    for (var item : execution.cases()) {
      String prompt = promptModular(execution.rubric(), item, activeSkills, execution.userPrompt());
      var reply =
          gateway.invoke(
              credential,
              execution.deployment().modelId(),
              prompt,
              settings.settings(),
              Duration.ofSeconds(EVALUATION_TIMEOUT_SECONDS));
      Map<String, Integer> dynamicScores =
          parseScoresModular(reply.text(), execution.dimensionKeys());
      if (reply.providerFingerprint() != null) {
        fingerprint = reply.providerFingerprint();
      }
      runs.saveCaseModular(runId, item, dynamicScores, execution.dynamicWeights());
      usage.recordUsage(
          execution.deployment().id(), "EVALUATION", reply.inputTokens(), reply.outputTokens());
      allHuman.add(item.dynamicHumanScores());
      allModel.add(dynamicScores);
      runs.progress(runId, ++completed * PROGRESS_SCALE / total);
    }
    var metrics = CalibrationMetrics.assessDynamic(allHuman, allModel, execution.dynamicWeights());
    runs.recordInference(runId, json.writeValueAsString(settings.auditView()), fingerprint);
    runs.finish(runId, metrics.passed(), metrics.maeFinal(), metrics.maxIndividualError());
    boolean outdated = skillsChanged(runId, execution);
    if (outdated) {
      runs.expire(runId, "SKILLS_CHANGED");
    }
    runs.refreshStability(runId);
    return metrics.passed() && !outdated;
  }

  /** Indica si el curso cambió sus skills mientras corría la calibración.
   * @param runId corrida que termina
   * @param execution datos de la corrida
   * @return true si la versión de skills registrada ya no es la vigente */
  private boolean skillsChanged(UUID runId, CalibrationRunRepository.Execution execution) {
    return execution.courseId() != null
        && skillsVersions
            .map(versions -> versions.isOutdated(runId, execution.courseId()))
            .orElse(false);
  }

  /** T-658: una corrida institucional habilita (o vuelve a dejar en candidato)
   * el deployment.
   * @param execution corrida ya ejecutada
   * @param passed true si la corrida pasó los umbrales de PAR-14 */
  private void settlePlatformOutcome(CalibrationRunRepository.Execution execution, boolean passed) {
    if (STAGE_PLATFORM.equals(execution.run().stage())) {
      if (passed) {
        usage.activate(execution.deployment().id());
      } else {
        usage.excludeFromCalibrationTarget(execution.deployment().id());
      }
    }
  }

  private String prompt(String rubric, CalibrationRunRepository.Case item) {
    return prompts.prompt(rubric, item);
  }

  /** Arma el prompt de evaluación con rúbrica, instrucciones y habilidades.
   * @param rubric rúbrica aplicable
   * @param item caso a evaluar
   * @param skills habilidades activas
   * @param userPrompt instrucciones docentes
   * @return prompt para el proveedor */
  String promptModular(
      String rubric,
      CalibrationRunRepository.Case item,
      List<EvaluatorSkill> skills,
      String userPrompt) {
    return prompts.promptModular(rubric, item, skills, userPrompt);
  }

  private Map<Dimension, Integer> parseScores(String value) {
    return prompts.parseScores(value);
  }

  /** @param value respuesta cruda del evaluador (puede venir con fences de
   *     Markdown)
   * @param dimensionKeys claves de dimensión esperadas
   * @return puntaje entero por dimensión
   * @throws IllegalArgumentException si la respuesta no es JSON válido */
  Map<String, Integer> parseScoresModular(String value, List<String> dimensionKeys) {
    return prompts.parseScoresModular(value, dimensionKeys);
  }

  private Diagnostic diagnostic(Exception failure) {
    String message = failure.getMessage() == null ? "" : failure.getMessage();
    if (message.contains("formato de evaluación")) {
      return new Diagnostic(
          "MALFORMED_MODEL_RESPONSE",
          "El modelo respondió, pero no devolvió los cinco puntajes enteros requeridos.");
    }
    if (message.contains("HTTP 429")) {
      return new Diagnostic(
          "PROVIDER_RATE_LIMIT",
          "El proveedor limitó las solicitudes. Esperá un momento y reintentá.");
    }
    if (message.contains("HTTP 5")) {
      return new Diagnostic(
          "PROVIDER_UNAVAILABLE", "El proveedor tuvo un error temporal. Reintentá más tarde.");
    }
    if (message.contains("No se pudo conectar")) {
      return new Diagnostic(
          "PROVIDER_CONNECTION_FAILED",
          "No se pudo conectar con el proveedor. Verificá la credencial, el modelo y la"
              + " conectividad.");
    }
    return new Diagnostic(
        "CALIBRATION_EXECUTION_FAILED",
        "La calibración no pudo completarse. Revisá la configuración del modelo e intentá"
            + " nuevamente.");
  }

  private record Diagnostic(String code, String detail) { }
}
