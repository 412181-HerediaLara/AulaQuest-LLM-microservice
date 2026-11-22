package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy.EffectiveSettings;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationEffectProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEffectPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEffectPort.Baseline;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationLevels;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ProfileHash;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamDimensionOutcome;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.IntFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Efecto demostrable de una calibración. Planifica la corrida "sin paquete"
 * (qué casos ya tienen una respuesta reutilizable y cuántas llamadas faltan),
 * guarda lo obtenido por hash de entrada y lo compara con la corrida normal.
 * La corrida "sin" nunca decide el veredicto de la calibración. */
@Component
final class CalibrationEffectMeasurer {
  /** Versión del prompt base: cambiarla invalida las respuestas guardadas. */
  static final String BASE_PROMPT_VERSION = "effect-base-2";
  /** Logger. */
  private static final Logger LOG =
      LoggerFactory.getLogger(CalibrationEffectMeasurer.class);
  /** Etapa de la corrida institucional, que no tiene paquete docente. */
  private static final String STAGE_PLATFORM = "PLATFORM";

  /** Dónde se guardan las respuestas "sin" y el efecto. */
  private final CalibrationEffectPort port;
  /** Propiedades del efecto (`llm.calibration.effect`). */
  private final CalibrationEffectProperties properties;
  /** Serializador de la entrada que se hashea. */
  private final ObjectMapper json;

  /** Reglas del docente congeladas con la corrida; nulo sin memoria. */
  private CourseEvaluatorRulesPort rules;

  /**
   * Guía base de la corrida: es de la plataforma, así que también va en la
   * corrida "sin".
   */
  private ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideService guides;

  /** @param guidesParam guía base congelada con cada corrida */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setBaseGuides(ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideService guidesParam) {
    this.guides = guidesParam;
  }

  /** @param rulesParam reglas del docente, para excluir sus casos de origen */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setRules(CourseEvaluatorRulesPort rulesParam) {
    this.rules = rulesParam;
  }

  CalibrationEffectMeasurer(CalibrationEffectPort portParam,
      CalibrationEffectProperties propertiesParam, ObjectMapper jsonParam) {
    this.port = Objects.requireNonNull(portParam, "port es obligatorio");
    this.properties =
        Objects.requireNonNull(propertiesParam, "properties es obligatorio");
    this.json = Objects.requireNonNull(jsonParam, "json es obligatorio");
  }

  /** Qué se hace con la corrida "sin" de una calibración.
   * @param hashes hash de entrada de cada caso, en el orden de los casos;
   *     vacío si no se mide
   * @param cached respuestas "sin" ya guardadas, por hash
   * @param callsPerCase llamadas del peor caso de un caso a evaluar */
  record Plan(List<String> hashes, Map<String, Baseline> cached,
      int callsPerCase) {
    /** Sin corrida "sin": apagado, o no aplica a la corrida. */
    static final Plan NONE = new Plan(List.of(), Map.of(), 0);

    // Copias defensivas.
    Plan {
      hashes = List.copyOf(hashes);
      cached = Map.copyOf(cached);
    }

    /** @return si la calibración mide su efecto */
    boolean active() {
      return !hashes.isEmpty();
    }

    /** @return llamadas a reservar: solo los casos sin respuesta guardada */
    int pendingCalls() {
      long pending = hashes.stream()
          .filter(hash -> !cached.containsKey(hash)).count();
      return (int) pending * callsPerCase;
    }
  }

  /** Notas de la corrida normal, para comparar.
   * @param human nota de referencia por caso y dimensión
   * @param model nota con el paquete, por caso y dimensión
   * @param doubtful casos (desde 1) en que el equipo declaró duda */
  record Side(List<Map<String, Integer>> human,
      List<Map<String, Integer>> model, Set<Integer> doubtful) { }

  /** Un caso evaluado sin el paquete.
   * @param scores nota por dimensión
   * @param doubtful si el equipo declaró duda */
  record Without(Map<String, Integer> scores, boolean doubtful) {
    /** @param repeated notas del caso, o el caso fallido
     * @param outcomes lectura del equipo; vacío sin equipo
     * @return el caso sin paquete
     * @throws RuntimeException la falla del caso, si no tuvo notas */
    static Without of(CalibrationCaseEvaluator.RepeatedScores<?> repeated,
        List<TeamDimensionOutcome> outcomes) {
      if (repeated.failed()) {
        throw repeated.failure();
      }
      Map<String, Integer> scores = new LinkedHashMap<>();
      repeated.median().forEach((key, score) -> scores.put(
          key instanceof Dimension dimension ? dimension.name()
              : String.valueOf(key), score));
      return new Without(scores,
          outcomes.stream().anyMatch(TeamDimensionOutcome::doubtful));
    }
  }

  // Entradas de la medición del efecto.
  /** @param execution datos de la corrida
   * @param thresholds umbrales con los que se mide la distancia
   * @param standard true con la rúbrica de cinco dimensiones fijas
   * @param plan hash y respuestas guardadas de cada caso
   * @param with notas de la corrida normal
   * @param fresh evalúa un caso sin el paquete */
  record Request(CalibrationRunExecution execution,
      CalibrationMetrics.Thresholds thresholds, boolean standard, Plan plan,
      Side with, IntFunction<Without> fresh) { }

  // Plan de una corrida con un medidor que puede faltar o fallar.
  static Plan planOrNone(CalibrationEffectMeasurer measurer, UUID runId,
      CalibrationRunExecution execution, EffectiveSettings settings,
      CalibrationTeam team, int callsPerCase) {
    if (measurer == null) {
      return Plan.NONE;
    }
    try {
      return measurer.plan(runId, execution, settings, team, callsPerCase);
    } catch (RuntimeException failure) {
      LOG.warn("No se pudo planificar el efecto de la calibración {} [tipo={}]",
          runId, failure.getClass().getSimpleName());
      return Plan.NONE;
    }
  }

  /** @param execution corrida
   * @return si mide su efecto: propiedad encendida y calibración de curso */
  boolean applies(CalibrationRunExecution execution) {
    return properties.enabled() && execution.courseId() != null
        && !STAGE_PLATFORM.equals(execution.run().identity().stage())
        && !execution.content().cases().isEmpty();
  }

  // Arma el plan: hash de cada caso y respuestas ya guardadas. Con
  // callsPerCase (llamadas del peor caso) se sabe cuántas hay que reservar.
  Plan plan(UUID runId, CalibrationRunExecution execution,
      EffectiveSettings settings, CalibrationTeam team, int callsPerCase) {
    if (!applies(execution)) {
      return Plan.NONE;
    }
    List<String> hashes = new ArrayList<>();
    for (CalibrationCase item : execution.content().cases()) {
      hashes.add(inputHash(execution, settings, team, item));
    }
    return new Plan(hashes, port.findBaselines(runId, hashes), callsPerCase);
  }

  // Hash de lo que determina la respuesta sin paquete de un caso: rúbrica
  // con anclas, caso, modelo, equipo, perfil y versión del prompt base. No
  // incluye la semilla ni skills, instrucciones o reglas del docente.
  String inputHash(CalibrationRunExecution execution,
      EffectiveSettings settings, CalibrationTeam team, CalibrationCase item) {
    var content = execution.content();
    var deployment = execution.run().deployment();
    Map<String, Object> input = new LinkedHashMap<>();
    input.put("promptVersion", BASE_PROMPT_VERSION);
    // La guía base va también en la corrida sin paquete: otra versión, otra respuesta.
    input.put("baseGuideHash", guides == null ? "" : guides.forRun(execution.run().identity().id()).hash());
    input.put("rubricKind", content.rubricKind());
    input.put("rubric", content.rubric());
    input.put("dimensionKeys", content.dimensionKeys());
    input.put("anchors", execution.scoring().anchorScores());
    input.put("transcript", item.transcript());
    input.put("challengeContext", item.challengeContext());
    input.put("evaluator", member(deployment.id(), deployment.modelId(), null));
    input.put("settings", withoutSeeds(settings.auditView()));
    input.put("evaluatorB", team.complete() ? member(team.evaluatorB()) : null);
    input.put("arbiter", team.complete() ? member(team.arbiter()) : null);
    try {
      return ProfileHash.sha256(json.writeValueAsString(input));
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudo hashear la entrada", e);
    }
  }

  private static Map<String, Object> member(CalibrationTeam.Member member) {
    return member(member.deploymentId(), member.modelId(),
        member.modelVersion());
  }

  private static Map<String, Object> member(UUID deploymentId, String modelId,
      String modelVersion) {
    Map<String, Object> described = new LinkedHashMap<>();
    described.put("deploymentId",
        deploymentId == null ? null : deploymentId.toString());
    described.put("modelId", modelId);
    described.put("modelVersion", modelVersion);
    return described;
  }

  // La semilla cambia de una corrida a otra y no es parte de lo medido.
  private static Map<String, Object> withoutSeeds(Map<String, Object> audit) {
    Map<String, Object> stable = new LinkedHashMap<>(audit);
    stable.remove("seed");
    if (stable.get("profile") instanceof Map<?, ?> profile) {
      Map<Object, Object> copy = new LinkedHashMap<>(profile);
      copy.remove("seedBase");
      stable.put("profile", copy);
    }
    return stable;
  }

  // Evalúa los casos sin el paquete, compara y guarda el efecto. Es
  // informativo: si algo falla, la calibración sigue sin efecto.
  void measureAndStore(UUID runId, CalibrationCaseEvaluator evaluator,
      Request request) {
    try {
      var measured = measure(runId, evaluator, request);
      if (measured != null) {
        port.recordEffect(runId, measured.overall());
        if (measured.newCases() != null) {
          port.recordNewCasesEffect(runId, measured.newCases());
        }
      }
    } catch (RuntimeException failure) {
      LOG.warn("No se pudo medir el efecto de la calibración {} [tipo={}]",
          runId, failure.getClass().getSimpleName());
    }
  }

  /** @param overall efecto sobre todos los casos
   * @param newCases efecto de la corrida si entraron reglas nuevas, o nulo */
  private record Measured(CalibrationEffect.Result overall, CalibrationEffect.Result newCases) { }

  private Measured measure(UUID runId,
      CalibrationCaseEvaluator evaluator, Request request) {
    int total = request.with().model().size();
    List<Without> without = new ArrayList<>(total);
    var results = evaluator.<Without>startCases(total,
        index -> cachedOrFresh(runId, request, index));
    try {
      for (int index = 0; index < total; index++) {
        without.add(results.await(index));
      }
    } finally {
      results.cancel();
    }
    // Se compara sobre los mismos casos: uno en duda en cualquiera de las
    // dos variantes no cuenta en ninguna.
    Set<Integer> doubtful = new TreeSet<>(request.with().doubtful());
    for (int index = 0; index < total; index++) {
      if (without.get(index).doubtful()) {
        doubtful.add(index + 1);
      }
    }
    if (doubtful.size() >= total) {
      LOG.info("Todos los casos en duda en alguna variante: sin efecto");
      return null;
    }
    var withoutScores = without.stream().map(Without::scores).toList();
    var overall = CalibrationEffect.compare(
        measurement(request, request.with().model(), doubtful),
        measurement(request, withoutScores, doubtful), properties.tolerance());
    return new Measured(overall, newCasesEffect(request, overall));
  }

  // Las reglas nuevas se miden con el golden set del docente: si alguna entró
  // en la versión que congeló la corrida, su efecto es el de la corrida. Nulo
  // si ninguna regla entró en esta versión.
  private CalibrationEffect.Result newCasesEffect(Request request, CalibrationEffect.Result overall) {
    var execution = request.execution();
    if (rules == null || execution.courseId() == null
        || rules.newRuleIds(execution.run().identity().id(), execution.courseId()).isEmpty()) {
      return null;
    }
    return overall;
  }

  // La respuesta guardada con la misma entrada o, si no hay, una evaluación
  // nueva que queda guardada para otras corridas.
  private Without cachedOrFresh(UUID runId, Request request, int index) {
    String hash = request.plan().hashes().get(index);
    Baseline cached = request.plan().cached().get(hash);
    if (cached != null) {
      return new Without(cached.scores(), cached.doubtful());
    }
    Without fresh = request.fresh().apply(index);
    save(runId, hash, new Baseline(fresh.scores(), fresh.doubtful()));
    return fresh;
  }

  private void save(UUID runId, String hash, Baseline baseline) {
    try {
      port.saveBaseline(runId, hash, baseline);
    } catch (RuntimeException failure) {
      // Reutilizar es una optimización: perder el guardado solo cuesta
      // llamadas en otra corrida.
      LOG.warn("No se pudo guardar la respuesta sin paquete de {} [tipo={}]",
          runId, failure.getClass().getSimpleName());
    }
  }

  // Distancia a la referencia (error medio de la nota final) y acuerdo de
  // nivel.
  private static CalibrationEffect.Measurement measurement(Request request,
      List<Map<String, Integer>> model, Set<Integer> doubtful) {
    var scoring = request.execution().scoring();
    var human = request.with().human();
    var anchors = scoring.anchorScores();
    CalibrationMetrics.Result metrics = request.standard()
        ? CalibrationMetrics.assess(standardCases(human, model),
            scoring.weights(), request.thresholds(), anchors, doubtful)
        : CalibrationMetrics.assessDynamic(
            new CalibrationMetrics.DynamicCases(human, model, doubtful),
            scoring.dynamicWeights(), request.thresholds(), anchors);
    var levels = CalibrationLevels.measure(human, model, anchors, 0, doubtful);
    return new CalibrationEffect.Measurement(metrics.maeFinal(),
        levels == null ? null : levels.agreement());
  }

  private static List<CalibrationMetrics.CaseScores> standardCases(
      List<Map<String, Integer>> human, List<Map<String, Integer>> model) {
    List<CalibrationMetrics.CaseScores> cases = new ArrayList<>(model.size());
    for (int index = 0; index < model.size(); index++) {
      cases.add(new CalibrationMetrics.CaseScores(
          dimensions(human.get(index)), dimensions(model.get(index))));
    }
    return cases;
  }

  private static Map<Dimension, Integer> dimensions(
      Map<String, Integer> named) {
    Map<Dimension, Integer> scores = new java.util.EnumMap<>(Dimension.class);
    named.forEach((name, score) -> scores.put(Dimension.valueOf(name), score));
    return scores;
  }
}
