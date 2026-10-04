package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationCaseResultRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseGoldenSetRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RubricVersionRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.CaseScores;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationRun;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseDetail;
import com.fasterxml.jackson.databind.JsonNode;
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
import org.springframework.transaction.annotation.Transactional;

/** Corre un run `RUNNING` de punta a punta (`LLM-S01-H10`/`LLM-S03-H01`):
 * invoca {@link ModelInvocationService} (función {@link
 * ModelFunction#EVALUATOR}) por caso del golden set, persiste
 * `calibration_case_results`, calcula PAR-14 con {@link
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
  private final CalibrationRunRepository runs;
  /** Repositorio de rúbricas, de donde se toman pesos y prompts. */
  private final RubricVersionRepository rubrics;
  /** Repositorio del golden set, de donde se toman los casos a evaluar. */
  private final CourseGoldenSetRepository goldenSets;
  /** Repositorio donde se persiste el resultado de cada caso evaluado. */
  private final CalibrationCaseResultRepository caseResults;
  /** Invocación al modelo evaluador, vía AI Gateway. */
  private final ModelInvocationService models;
  /** Servicio de flujo de calibración, para cerrar el run al terminar. */
  private final CalibrationWorkflowService workflow;
  /** Mapper Jackson usado para parsear la respuesta del evaluador. */
  private final ObjectMapper mapper;
  /** Timeout aplicado a cada invocación del modelo evaluador. */
  private final Duration timeout;

  /** Repositorios de solo lectura/escritura que este runner necesita, ya
   * agrupados para no superar el máximo de parámetros del constructor.
   * @param runs repositorio de corridas de calibración
   * @param caseResults repositorio de resultados por caso evaluado
   * @param rubrics repositorio de rúbricas
   * @param goldenSets repositorio del golden set */
  public record Repositories(
      CalibrationRunRepository runs,
      CalibrationCaseResultRepository caseResults,
      RubricVersionRepository rubrics,
      CourseGoldenSetRepository goldenSets) { }

  /** @param repositories repositorios de corrida, resultados, rúbricas y
   *     golden set
   * @param modelsParam invocación al modelo evaluador
   * @param workflowParam servicio de flujo de calibración
   * @param mapperParam mapper Jackson para la respuesta del evaluador
   * @param timeoutMs timeout de invocación al modelo, en milisegundos */
  public CalibrationEvaluationRunner(
      Repositories repositories,
      ModelInvocationService modelsParam,
      CalibrationWorkflowService workflowParam,
      ObjectMapper mapperParam,
      @Value("${llm.calibrations.evaluation-timeout-ms:8000}") long timeoutMs) {
    this.runs = repositories.runs();
    this.rubrics = repositories.rubrics();
    this.goldenSets = repositories.goldenSets();
    this.caseResults = repositories.caseResults();
    this.models = modelsParam;
    this.workflow = workflowParam;
    this.mapper = mapperParam;
    this.timeout = Duration.ofMillis(timeoutMs);
  }

  /** Evalúa de punta a punta un run en estado RUNNING: invoca al evaluador por
   * cada caso del golden set, persiste los resultados y cierra el run (éxito o
   * falla).
   * @param runId id de la corrida de calibración a evaluar */
  @Transactional
  public void run(UUID runId) {
    var run = runs.findById(runId).orElse(null);
    if (run == null) {
      LOG.warn("Calibration run {} disappeared before it could be evaluated", runId);
      return;
    }
    try {
      evaluate(runId, run);
    } catch (Exception exception) {
      LOG.warn(
          "Calibration run {} failed while evaluating cases: {}", runId, exception.getMessage());
      workflow.finish(runId, false);
    }
  }

  private void evaluate(UUID runId, CalibrationRun run) {
    String kind = rubrics.rubricKindOf(run.rubricVersionId());
    if (KIND_MODULAR_CUSTOM.equalsIgnoreCase(kind)) {
      throw new UnsupportedOperationException(
          "La calibración de rúbricas modulares (MODULAR_CUSTOM) todavía no está soportada "
              + "por la restricción de integridad del golden set");
    }

    var rendered = EvaluatorPrompt.render(rubrics.weightsAndPrompts(run.rubricVersionId()));
    Map<Dimension, Integer> weights = rendered.dimensionWeights();
    String systemPrompt = rendered.systemPrompt();

    List<GoldenSetCaseDetail> cases = goldenSets.casesOf(run.goldenSetVersionId());
    List<CaseScores> caseScores = new ArrayList<>();
    for (GoldenSetCaseDetail testCase : cases) {
      caseScores.add(evaluateCase(runId, testCase, systemPrompt, weights));
    }

    CalibrationMetrics.Result result = CalibrationMetrics.assess(caseScores, weights);
    runs.recordProgress(
        runId, PROGRESS_COMPLETE, result.maeFinal().doubleValue(), result.maxIndividualError());
    workflow.finish(runId, result.passed());
  }

  private CaseScores evaluateCase(
      UUID runId,
      GoldenSetCaseDetail testCase,
      String systemPrompt,
      Map<Dimension, Integer> weights) {
    String userPrompt =
        EvaluatorPrompt.userPrompt(testCase.challengeContext(), testCase.transcript());
    var result = models.invoke(ModelFunction.EVALUATOR, systemPrompt, userPrompt, timeout);

    Map<Dimension, Integer> humanScores = EvaluatorPrompt.scoresFrom(testCase.referenceScores());
    Map<Dimension, Integer> modelScores = EvaluatorPrompt.scoresFrom(parse(result.text()));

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
        new CalibrationCaseResultRepository.CaseResult(
            new CalibrationCaseResultRepository.CaseIdentity(runId, testCase.id()),
            new CalibrationCaseResultRepository.Scores(toJson(modelScores), humanFinal, modelFinal),
            new CalibrationCaseResultRepository.Errors(toJson(dimensionErrors), finalError)));
    return new CaseScores(humanScores, modelScores);
  }

  private JsonNode parse(String text) {
    try {
      return mapper.readTree(text);
    } catch (Exception exception) {
      throw new IllegalStateException("La respuesta del evaluador no es JSON válido", exception);
    }
  }

  private String toJson(Map<Dimension, Integer> scores) {
    ObjectNode node = mapper.createObjectNode();
    scores.forEach(
        (dimension, value) -> node.put(dimension.name().toLowerCase(Locale.ROOT), value));
    return node.toString();
  }
}
