package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCaseResultData;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationThresholds;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCaseResultPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunProgressPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetCasesPort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.CaseScores;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationRun;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseDetail;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Corre un run `RUNNING` de punta a punta (`LLM-S01-H10`/`LLM-S03-H01`):
 * invoca {@link ModelInvocationService} (función {@link
 * ModelFunction#EVALUATOR}) por caso del golden set, persiste
 * `calibration_case_results`, calcula el veredicto con {@link
 * CalibrationMetrics#assess} y cierra el run con {@link
 * CalibrationWorkflowService#finish}. Antes solo llegaba a `RUNNING`. */
@Component
public class CalibrationEvaluationRunner {
  /** Logger para corridas que desaparecen o fallan al evaluarse. */
  private static final Logger LOG = LoggerFactory.getLogger(CalibrationEvaluationRunner.class);
  /** Divisor para convertir un peso porcentual entero en factor decimal. */
  private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
  /** Valor de progreso (%) que marca una corrida como completada. */
  private static final int PROGRESS_COMPLETE = 100;
  /** Clase de rúbrica modular/custom. */
  private static final String KIND_MODULAR_CUSTOM = RubricKind.MODULAR_CUSTOM.name();

  /** Repositorio de corridas de calibración. */
  private final CalibrationRunProgressPort runs;
  /** Repositorio de rúbricas, de donde se toman pesos y prompts. */
  private final EffectiveRubricConfigurationPort rubrics;
  /** Repositorio del golden set, de donde se toman los casos a evaluar. */
  private final GoldenSetCasesPort goldenSets;
  /** Repositorio donde se persiste el resultado de cada caso evaluado. */
  private final CalibrationCaseResultPort caseResults;
  /** Invocación al modelo evaluador, vía AI Gateway. */
  private final ModelInvocationService models;
  /** Servicio de flujo de calibración, para cerrar el run al terminar. */
  private final CalibrationWorkflowService workflow;
  /** Mapper Jackson usado para parsear la respuesta del evaluador. */
  private final ObjectMapper mapper;
  /** Parser del contrato EVALUATOR, compatible con sus variantes estándar y modular. */
  private final CalibrationEvaluationPrompts prompts;
  /** Timeout aplicado a cada invocación del modelo evaluador. */
  private final Duration timeout;
  /** Umbrales de calibración (`llm.calibration.verdict`) con los que se decide si la calibración aprueba. */
  private final CalibrationThresholds limits;

  /** Repositorios de solo lectura/escritura que este runner necesita, ya
   * agrupados para no superar el máximo de parámetros del constructor.
   * @param runs repositorio de corridas de calibración
   * @param caseResults repositorio de resultados por caso evaluado
   * @param rubrics repositorio de rúbricas
   * @param goldenSets repositorio del golden set */
  public record Repositories(
      CalibrationRunProgressPort runs,
      CalibrationCaseResultPort caseResults,
      EffectiveRubricConfigurationPort rubrics,
      GoldenSetCasesPort goldenSets) { }

  /** @param repositories repositorios que necesita el runner
   * @param modelsParam invocación al modelo evaluador
   * @param workflowParam servicio de flujo de calibración
   * @param mapperParam mapper Jackson de la respuesta del evaluador
   * @param timeoutMs timeout de invocación al modelo, en milisegundos
   * @param limitsParam umbrales de calibración (`llm.calibration.verdict`) */
  public CalibrationEvaluationRunner(
      Repositories repositories,
      ModelInvocationService modelsParam,
      CalibrationWorkflowService workflowParam,
      ObjectMapper mapperParam,
      @Value("${llm.calibrations.evaluation-timeout-ms:8000}") long timeoutMs,
      CalibrationThresholds limitsParam) {
    this.limits = limitsParam;
    this.runs = repositories.runs();
    this.rubrics = repositories.rubrics();
    this.goldenSets = repositories.goldenSets();
    this.caseResults = repositories.caseResults();
    this.models = modelsParam;
    this.workflow = workflowParam;
    this.mapper = mapperParam;
    this.prompts = new CalibrationEvaluationPrompts(mapperParam);
    this.timeout = Duration.ofMillis(timeoutMs);
  }

  /** Evalúa de punta a punta un run en estado RUNNING: invoca al evaluador por
   * cada caso del golden set, persiste los resultados y cierra el run (éxito o
   * falla).
   * @param runId id de la corrida de calibración a evaluar */
  public void run(UUID runId) {
    var run = runs.findById(runId).orElse(null);
    if (run == null) {
      LOG.warn("Calibration run {} disappeared before it could be evaluated", runId);
      return;
    }
    try {
      AiCallAttribution current = AiCallScope.current();
      AiCallAttribution attribution = current.domain() == AiCallDomain.UNATTRIBUTED
          ? new AiCallAttribution(AiCallDomain.PLATFORM, current.courseCohortId(), current.userId()) : current;
      AiCallScope.with(attribution, () -> {
        evaluate(runId, run);
        return null;
      });
    } catch (Exception exception) {
      LOG.warn(
          "Calibration run {} failed while evaluating cases [type={}]", runId, exception.getClass().getSimpleName());
      workflow.finish(runId, false);
    }
  }

  private void evaluate(UUID runId, CalibrationRun run) {
    var thresholds = limits.forInstitutionalRun();
    String kind = rubrics.rubricKindOf(run.rubricVersionId());
    if (KIND_MODULAR_CUSTOM.equalsIgnoreCase(kind)) {
      evaluateModular(runId, run, thresholds);
      return;
    }

    var rendered = EvaluatorPrompt.render(rubrics.weightsAndPrompts(run.rubricVersionId()));
    Map<Dimension, Integer> weights = rendered.dimensionWeights();
    String systemPrompt = rendered.systemPrompt();

    List<GoldenSetCaseDetail> cases = goldenSets.casesOf(run.goldenSetVersionId());
    List<CaseScores> caseScores = new ArrayList<>();
    for (GoldenSetCaseDetail testCase : cases) {
      caseScores.add(evaluateCase(runId, testCase, systemPrompt, weights));
    }

    CalibrationMetrics.Result result = CalibrationMetrics.assess(caseScores, weights, thresholds);
    runs.recordProgress(
        runId, PROGRESS_COMPLETE, result.maeFinal().doubleValue(), result.maxIndividualError());
    workflow.finish(runId, result.passed());
  }

  /**
   * Ejecuta la ruta de compatibilidad del runner histórico con dimensiones libres.
   * La cola de producción usa {@link RealCalibrationExecutor}, pero este runner
   * también debe conservar la semántica modular para integraciones.
   * @param runId identificador de corrida
   * @param run datos persistidos de la corrida
   * @param thresholds umbrales efectivos para esta corrida
   */
  private void evaluateModular(UUID runId, CalibrationRun run, CalibrationMetrics.Thresholds thresholds) {
    var definitions = rubrics.effectiveDimensions(run.rubricVersionId());
    Map<String, BigDecimal> weights = new java.util.LinkedHashMap<>();
    for (var definition : definitions) {
      weights.put(definition.key(), definition.weight());
    }
    if (weights.isEmpty()) {
      throw new IllegalArgumentException("Una rúbrica modular debe tener dimensiones");
    }
    String profileHash = dynamicProfileHash(runId, weights);
    List<String> dimensionKeys = List.copyOf(weights.keySet());
    var invocationOptions = new ModelInvocationService.EvaluatorInvocationOptions(
        dimensionKeys, profileHash, false);
    String rubric = definitions.stream()
        .map(dimension -> dimension.key() + ": " + dimension.criterion())
        .collect(java.util.stream.Collectors.joining("\n"));
    List<Map<String, Integer>> human = new ArrayList<>();
    List<Map<String, Integer>> model = new ArrayList<>();
    for (GoldenSetCaseDetail testCase : goldenSets.casesOf(run.goldenSetVersionId())) {
      String prompt = "Evaluá con esta rúbrica personalizada:\n" + rubric;
      String userPrompt = EvaluatorPrompt.userPrompt(testCase.challengeContext(), testCase.transcript());
      var result = models.invokeEvaluator(
          ModelFunction.EVALUATOR, prompt, userPrompt, timeout,
          invocationOptions);
      if (result == null) {
        throw new IllegalStateException("El AI Gateway devolvió un resultado vacío");
      }
      Map<String, Integer> actual = modularScores(result.text(), dimensionKeys, profileHash);
      Map<String, Integer> expected = dynamicScores(testCase.referenceScores(), weights.keySet());
      recordDynamicCase(runId, testCase.id(), expected, actual, weights);
      human.add(expected);
      model.add(actual);
    }
    CalibrationMetrics.Result result = CalibrationMetrics.assessDynamic(human, model, weights, thresholds);
    runs.recordProgress(runId, PROGRESS_COMPLETE, result.maeFinal().doubleValue(),
        result.maxIndividualError());
    workflow.finish(runId, result.passed());
  }

  private Map<String, Integer> dynamicScores(
      com.fasterxml.jackson.databind.JsonNode scores, java.util.Set<String> keys) {
    Map<String, Integer> result = new java.util.LinkedHashMap<>();
    for (String key : keys) {
      var value = scores.fields();
      com.fasterxml.jackson.databind.JsonNode matched = null;
      while (value.hasNext()) {
        var entry = value.next();
        if (entry.getKey().equalsIgnoreCase(key)) {
          matched = entry.getValue();
          break;
        }
      }
      if (matched == null || !matched.canConvertToInt()) {
        throw new IllegalArgumentException("Falta el puntaje humano para " + key);
      }
      result.put(key, matched.asInt());
    }
    return Map.copyOf(result);
  }

  private void recordDynamicCase(UUID runId, UUID caseId, Map<String, Integer> human,
      Map<String, Integer> model, Map<String, BigDecimal> weights) {
    BigDecimal humanFinal = weightedScore(human, weights);
    BigDecimal modelFinal = weightedScore(model, weights);
    Map<String, Integer> errors = new java.util.LinkedHashMap<>();
    weights.keySet().forEach(key -> errors.put(key, Math.abs(human.get(key) - model.get(key))));
    caseResults.record(new CalibrationCaseResultData(
        new CalibrationCaseResultData.Identity(runId, caseId),
        new CalibrationCaseResultData.Scores(dynamicJson(model), humanFinal, modelFinal),
        new CalibrationCaseResultData.Errors(
            dynamicJson(errors), humanFinal.subtract(modelFinal).abs())));
  }

  private static BigDecimal weightedScore(Map<String, Integer> scores, Map<String, BigDecimal> weights) {
    BigDecimal total = BigDecimal.ZERO;
    for (var weight : weights.entrySet()) {
      total = total.add(BigDecimal.valueOf(scores.get(weight.getKey()))
          .multiply(weight.getValue()).divide(ONE_HUNDRED));
    }
    return total;
  }

  private CaseScores evaluateCase(
      UUID runId,
      GoldenSetCaseDetail testCase,
      String systemPrompt,
      Map<Dimension, Integer> weights) {
    String userPrompt =
        EvaluatorPrompt.userPrompt(testCase.challengeContext(), testCase.transcript());
    String profileHash = calibrationProfileHash(runId, weights);
    String profileJson = calibrationProfileJson(runId, weights);
    String calibrationPrompt = systemPrompt + "\nPerfil WP10-B de calibración: "
        + profileJson.substring(0, profileJson.length() - 1)
        + ",\"profileHash\":\"" + profileHash + "\"}"
        + "\nRespondé schemaVersion 1.0, profileHash y scores[].";
    ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult result;
    try {
      result = models.invokeEvaluator(ModelFunction.EVALUATOR, calibrationPrompt, userPrompt, timeout,
          new ModelInvocationService.EvaluatorInvocationOptions(
              weights.keySet().stream().map(dimension -> dimension.name().toLowerCase(Locale.ROOT)).toList(),
              profileHash, false));
    } catch (ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException invalid) {
      throw new IllegalArgumentException(
          "La respuesta de calibración no cumple WP10-B: " + invalid.getMessage(), invalid);
    }
    if (result == null) {
      throw new IllegalStateException("El AI Gateway devolvió un resultado vacío");
    }

    Map<Dimension, Integer> humanScores = EvaluatorPrompt.scoresFrom(testCase.referenceScores());
    Map<Dimension, Integer> modelScores = institutionalScores(result.text(), profileHash);

    BigDecimal humanFinal = BigDecimal.ZERO;
    BigDecimal modelFinal = BigDecimal.ZERO;
    Map<Dimension, Integer> dimensionErrors = new EnumMap<>(Dimension.class);
    for (Dimension dimension : Dimension.values()) {
      int human = humanScores.get(dimension);
      int model = modelScores.get(dimension);
      dimensionErrors.put(dimension, Math.abs(model - human));
      BigDecimal factor = BigDecimal.valueOf(weights.get(dimension)).divide(ONE_HUNDRED);
      humanFinal = humanFinal.add(BigDecimal.valueOf(human).multiply(factor));
      modelFinal = modelFinal.add(BigDecimal.valueOf(model).multiply(factor));
    }
    BigDecimal finalError = humanFinal.subtract(modelFinal).abs();

    caseResults.record(
        new CalibrationCaseResultData(
            new CalibrationCaseResultData.Identity(runId, testCase.id()),
            new CalibrationCaseResultData.Scores(
                toJson(modelScores), humanFinal, modelFinal),
            new CalibrationCaseResultData.Errors(toJson(dimensionErrors), finalError)));
    return new CaseScores(humanScores, modelScores);
  }

  private String calibrationProfileHash(UUID runId, Map<Dimension, Integer> weights) {
    return sha256(calibrationProfileJson(runId, weights));
  }

  private String dynamicProfileHash(UUID runId, Map<String, BigDecimal> weights) {
    var profile = mapper.createObjectNode();
    profile.put("calibrationRunId", runId.toString());
    var dimensions = profile.putArray("dimensions");
    weights.forEach((key, weight) -> dimensions.addObject().put("unitId", key).put("weight", weight));
    return sha256(profile.toString());
  }


  private String calibrationProfileJson(UUID runId, Map<Dimension, Integer> weights) {
    var profile = mapper.createObjectNode();
    profile.put("calibrationRunId", runId.toString());
    var dimensions = profile.putArray("dimensions");
    weights.forEach((dimension, weight) -> dimensions.addObject()
        .put("unitId", dimension.name().toLowerCase(Locale.ROOT)).put("weight", weight));
    try {
      return mapper.writeValueAsString(profile);
    } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
      throw new IllegalStateException("No se pudo serializar el perfil de calibración", error);
    }
  }

  private static String sha256(String text) {
    try {
      byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
          .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      return java.util.HexFormat.of().formatHex(digest);
    } catch (java.security.NoSuchAlgorithmException error) {
      throw new IllegalStateException("SHA-256 no disponible", error);
    }
  }

  private String toJson(Map<Dimension, Integer> scores) {
    ObjectNode node = mapper.createObjectNode();
    scores.forEach(
        (dimension, value) -> node.put(dimension.name().toLowerCase(Locale.ROOT), value));
    return node.toString();
  }

  private String dynamicJson(Map<String, Integer> scores) {
    ObjectNode node = mapper.createObjectNode();
    scores.forEach(node::put);
    return node.toString();
  }

  private Map<String, Integer> modularScores(
      String text, List<String> dimensionKeys, String profileHash) {
    return profileHash != null
        ? prompts.parseScoresModular(text, dimensionKeys, profileHash)
        : prompts.parseScoresModular(text, dimensionKeys);
  }

  private Map<Dimension, Integer> institutionalScores(String text, String profileHash) {
    return profileHash != null ? prompts.parseScores(text, profileHash) : prompts.parseScores(text);
  }
}
