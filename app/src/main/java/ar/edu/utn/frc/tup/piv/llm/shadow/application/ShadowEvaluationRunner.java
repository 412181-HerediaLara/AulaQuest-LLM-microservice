package ar.edu.utn.frc.tup.piv.llm.shadow.application;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RubricVersionRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorPrompt;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RealCaseAnonymizer;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricKind;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowMetrics;
import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowRun;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Ejecuta una corrida de shadow: por cada transcripción evalúa con la rúbrica
 * baseline y con la candidata (misma función EVALUATOR, mismo modelo, así la
 * diferencia es atribuible a la rúbrica), guarda ambos puntajes y al final
 * resume la comparación. <p>La salida se DESCARTA por construcción: el único
 * destino de escritura es {@link ShadowRunStore}. Este runner no depende de
 * outbox, Kafka ni de las tablas de calibración/evaluación (lo verifica. */
@Component
public class ShadowEvaluationRunner {
  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ShadowEvaluationRunner.class);
  /** Factor para expresar el progreso como porcentaje entero. */
  private static final int PROGRESS_SCALE = 100;

  /** Destino de escritura de resultados de la corrida; el único permitido para
   * este runner. */
  private final ShadowRunStore store;
  /** Fuente de los pesos y prompts de las rúbricas baseline/candidata. */
  private final RubricVersionRepository rubrics;
  /** Usado para invocar al modelo evaluador sobre cada transcripción. */
  private final ModelInvocationService models;
  /** Fuente de muestras a evaluar, indexada por {@link ShadowRun.Source}. */
  private final Map<ShadowRun.Source, ShadowSampleSource> sources;
  /** Usado para parsear la respuesta JSON del evaluador. */
  private final ObjectMapper mapper;
  /** Timeout aplicado a cada invocación individual del evaluador. */
  private final Duration timeout;
  /** Umbrales de MAE/sesgo, sin el umbral de divergencia (que es por-corrida). */
  private final ShadowMetrics.Criteria criteriaTemplate;
  /** Proporción máxima de casos fallidos aceptada para recomendar avanzar a
   * calibración. */
  private final double maxFailedShare;
  /** Guarda que verifica si el curso tiene IA habilitada. */
  private final CourseAiGuard guard;

  /** Umbrales de aceptación de una corrida de shadow, tunables por
   * configuración.
   * @param timeoutMs timeout, en ms, para cada evaluación individual
   * @param maxMae MAE máximo aceptado para recomendar avanzar a calibración
   * @param maxAbsBias sesgo absoluto máximo aceptado para recomendar avanzar
   * @param maxFailedShare proporción máxima de casos fallidos aceptada */
  public record Thresholds(
      long timeoutMs, double maxMae, double maxAbsBias, double maxFailedShare) { }

  /** @param storeParam destino de escritura de resultados de la corrida
   * @param rubricsParam fuente de pesos y prompts de las rúbricas
   * @param modelsParam servicio de invocación al modelo evaluador
   * @param sourcesParam fuentes de muestras, una por {@link ShadowRun.Source}
   * @param mapperParam parser de la respuesta JSON del evaluador
   * @param thresholds umbrales de aceptación de la corrida */
  public ShadowEvaluationRunner(
      ShadowRunStore storeParam,
      RubricVersionRepository rubricsParam,
      ModelInvocationService modelsParam,
      List<ShadowSampleSource> sourcesParam,
      ObjectMapper mapperParam,
      Thresholds thresholds) {
    this(
        storeParam,
        rubricsParam,
        modelsParam,
        sourcesParam,
        mapperParam,
        thresholds,
        new CourseAiGuard(id -> CourseAiMode.AI_ENABLED));
  }

  /** @param storeParam destino de escritura de resultados de la corrida
   * @param rubricsParam fuente de pesos y prompts de las rúbricas
   * @param modelsParam servicio de invocación al modelo evaluador
   * @param sourcesParam fuentes de muestras, una por {@link ShadowRun.Source}
   * @param mapperParam parser de la respuesta JSON del evaluador
   * @param thresholds umbrales de aceptación de la corrida
   * @param guardParam guarda para verificar si el curso puede usar IA */
  @Autowired
  public ShadowEvaluationRunner(
      ShadowRunStore storeParam,
      RubricVersionRepository rubricsParam,
      ModelInvocationService modelsParam,
      List<ShadowSampleSource> sourcesParam,
      ObjectMapper mapperParam,
      Thresholds thresholds,
      CourseAiGuard guardParam) {
    this.store = storeParam;
    this.rubrics = rubricsParam;
    this.models = modelsParam;
    this.sources =
        sourcesParam.stream().collect(Collectors.toMap(ShadowSampleSource::source, Function.identity()));
    this.mapper = mapperParam;
    this.timeout = Duration.ofMillis(thresholds.timeoutMs());
    this.criteriaTemplate =
        new ShadowMetrics.Criteria(
            0, thresholds.maxMae(), thresholds.maxAbsBias(), thresholds.maxFailedShare());
    this.maxFailedShare = thresholds.maxFailedShare();
    this.guard = guardParam;
  }

  /** Ejecuta la corrida de shadow identificada por {@code runId}: evalúa todas
   * las muestras con ambas rúbricas y guarda el resultado en {@link #store}; un
   * fallo inesperado marca la corrida como fallida en vez de propagar la
   * excepción. No hay puntos de extensión pensados para subclases.
   * @param runId identificador de la corrida a ejecutar */
  public void execute(UUID runId) {
    var run = store.findById(runId).orElse(null);
    if (run == null) {
      LOG.warn("Shadow run {} desapareció antes de ejecutarse", runId);
      return;
    }
    if (!guard.allows(run.courseId())) {
      LOG.info("Shadow run {} cancelado: curso {} sin IA", runId, run.courseId());
      store.fail(runId, "AI_DISABLED");
      return;
    }
    try {
      AiCallScope.with(
          new AiCallAttribution(
              AiCallDomain.EVALUATOR, run.courseId(), run.identity().createdByUserId()),
          () -> {
            evaluate(run);
            return null;
          });
    } catch (Exception failure) {
      LOG.warn("Shadow run {} falló: {}", runId, failure.getMessage());
      store.fail(runId, "SHADOW_EXECUTION_FAILED");
    }
  }

  private void evaluate(ShadowRun run) {
    var source = sources.get(run.source());
    if (source == null) {
      throw new IllegalStateException("No hay fuente para " + run.source());
    }
    String baselineKind = rubrics.rubricKindOf(run.baselineRubricVersionId());
    String candidateKind = rubrics.rubricKindOf(run.candidateRubricVersionId());
    if (RubricKind.MODULAR_CUSTOM.name().equalsIgnoreCase(baselineKind)
        || RubricKind.MODULAR_CUSTOM.name().equalsIgnoreCase(candidateKind)) {
      store.fail(
          run.id(),
          "UNSUPPORTED_MODULAR_RUBRIC: La evaluación en sombra de rúbricas modulares "
              + "todavía no está soportada");
      return;
    }
    var baseline = EvaluatorPrompt.render(rubrics.weightsAndPrompts(run.baselineRubricVersionId()));
    var candidate =
        EvaluatorPrompt.render(rubrics.weightsAndPrompts(run.candidateRubricVersionId()));
    if (baseline.dimensionWeights().size() != Dimension.values().length
        || candidate.dimensionWeights().size() != Dimension.values().length) {
      store.fail(run.id(), "INVALID_RUBRIC");
      return;
    }
    List<ShadowSampleSource.Sample> samples = source.load(run);
    if (samples.isEmpty()) {
      store.fail(run.id(), "NO_SAMPLES");
      return;
    }

    List<ShadowMetrics.CaseOutcome> outcomes = new ArrayList<>();
    int done = 0;
    for (var sample : samples) {
      var outcome = evaluateSample(sample, baseline, candidate);
      store.recordCase(run.id(), outcome);
      outcomes.add(outcome);
      store.recordProgress(run.id(), ++done * PROGRESS_SCALE / samples.size());
    }

    var criteria =
        new ShadowMetrics.Criteria(
            run.divergenceThreshold(),
            criteriaTemplate.maxMae(),
            criteriaTemplate.maxAbsBias(),
            maxFailedShare);
    store.complete(
        run.id(),
        ShadowMetrics.summarize(outcomes, baseline.dimensionWeights(), candidate.dimensionWeights(), criteria));
  }

  private ShadowMetrics.CaseOutcome evaluateSample(
      ShadowSampleSource.Sample sample,
      EvaluatorPrompt.Rendered baseline,
      EvaluatorPrompt.Rendered candidate) {
    Optional<Map<Dimension, Integer>> human =
        sample.humanScores() == null ? Optional.empty() : safeScores(sample.humanScores());
    try {
      JsonNode transcript = RealCaseAnonymizer.anonymize(sample.transcript());
      JsonNode context = RealCaseAnonymizer.anonymize(sample.challengeContext());
      String userPrompt = EvaluatorPrompt.userPrompt(context, transcript);
      var base =
          EvaluatorPrompt.scoresFrom(
              parse(
                  models
                      .invoke(ModelFunction.EVALUATOR, baseline.systemPrompt(), userPrompt, timeout)
                      .text()));
      var cand =
          EvaluatorPrompt.scoresFrom(
              parse(
                  models
                      .invoke(
                          ModelFunction.EVALUATOR, candidate.systemPrompt(), userPrompt, timeout)
                      .text()));
      return new ShadowMetrics.CaseOutcome(sample.sourceRef(), base, cand, human.orElse(null), null);
    } catch (Exception failure) {
      // Un caso fallido no tumba la corrida: queda contado y excluido de las métricas.
      LOG.info("Shadow: el caso {} falló: {}", sample.sourceRef(), failure.getMessage());
      return new ShadowMetrics.CaseOutcome(
          sample.sourceRef(), null, null, human.orElse(null), "EVALUATION_FAILED");
    }
  }

  private Optional<Map<Dimension, Integer>> safeScores(JsonNode node) {
    try {
      return Optional.of(EvaluatorPrompt.scoresFrom(node));
    } catch (RuntimeException invalid) {
      return Optional.empty();
    }
  }

  private JsonNode parse(String text) {
    try {
      return mapper.readTree(text);
    } catch (Exception invalid) {
      throw new IllegalStateException("La respuesta del evaluador no es JSON válido", invalid);
    }
  }
}
