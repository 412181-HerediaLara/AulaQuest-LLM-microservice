package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseScorer;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AuthoringModelScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Propuesta del modo A: una llamada arma los niveles de todas las dimensiones
 * y otra por caso, rotando bajo, medio y alto, arma la conversación. Las notas
 * de cada caso las pone el evaluador del curso, el mismo que la calibración
 * mide después. Todo pasa por el mismo validador que la confirmación. */
@Component
@DetailedPromptEnabled
public class RubricBundleTask implements AuthoringTask {
  /** Versión de las plantillas; viaja en la procedencia del bundle. */
  public static final String GENERATOR_VERSION = "rubric-bundle-v3";
  /** Veces que se arma un caso hasta que el evaluador lo ubica en su nivel. */
  static final int CASE_ATTEMPTS = 3;
  /** Plantilla de los niveles. */
  private static final String LEVELS = AuthoringPrompts.load("rubric-bundle-levels-system-v1.txt");
  /** Plantilla de un caso. */
  private static final String CASE = AuthoringPrompts.load("rubric-bundle-case-system-v2.txt");
  /** Turnos de una conversación propuesta. */
  private static final TypeReference<List<ProposedGoldenCase.Turn>> TURNS = new TypeReference<>() { };
  /** Nota por dimensión. */
  private static final TypeReference<Map<String, Integer>> SCORES = new TypeReference<>() { };
  /** Justificación por dimensión. */
  private static final TypeReference<Map<String, String>> REASONS = new TypeReference<>() { };
  /** Registro de casos que quedan con la nota del generador, sin prompts. */
  private static final Logger LOG = LoggerFactory.getLogger(RubricBundleTask.class);

  /** Modelo del asistente por el AI Gateway. */
  private final EvaluatorAuthoringModelPort model;
  /** Evaluador del curso, que pone la nota de cada caso. */
  private final ProposedCaseScorer scorer;
  /** JSON de entrada, salida y resultado. */
  private final AuthoringJson json;
  /** Constructor de nodos. */
  private final ObjectMapper mapper;

  /** @param modelParam modelo del asistente
   * @param scorerParam evaluador que puntúa cada caso
   * @param mapperParam serializador JSON */
  public RubricBundleTask(EvaluatorAuthoringModelPort modelParam, ProposedCaseScorer scorerParam,
      ObjectMapper mapperParam) {
    this.model = modelParam;
    this.scorer = scorerParam;
    this.json = new AuthoringJson(mapperParam);
    this.mapper = mapperParam;
  }

  /** {@inheritDoc}. */
  @Override
  public AuthoringJobKind kind() {
    return AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL;
  }

  /** {@inheritDoc}. */
  @Override
  public String run(String input) {
    RubricAuthoringInput request = json.read(input, RubricAuthoringInput.class);
    String data = RubricAuthoringData.of(request, json);
    var levelsReply = ask(request, LEVELS, data);
    JsonNode levels = json.modelObject(levelsReply.text()).get("dimensions");
    ObjectNode root = mapper.createObjectNode();
    root.put("schema_version", RubricBundle.SCHEMA_VERSION);
    root.set("dimensions", levels);
    String casePrompt = data + AuthoringPrompts.delimit("rubrica", levels == null ? "[]" : levels.toString());
    ArrayNode cases = root.putArray("golden_cases");
    String modelId = levelsReply.model();
    for (int i = 0; i < request.caseCount(); i++) {
      String level = ProposedGoldenCase.LEVELS.get(i % ProposedGoldenCase.LEVELS.size());
      var reply = ask(request, CASE, casePrompt + "NIVEL: " + level + "\n");
      cases.add(goldenCase(level, json.modelObject(reply.text())));
      modelId = reply.model();
    }
    RubricBundle drafted = validated(root, request, modelId);
    var context = new Drafting(request, drafted.dimensions(), casePrompt);
    for (int i = 0; i < cases.size(); i++) {
      cases.set(i, scored((ObjectNode) cases.get(i), drafted.goldenCases().get(i), context));
    }
    RubricBundle bundle = validated(root, request, modelId);
    bundle.goldenCases().forEach(c -> requireCoherent(c, bundle));
    return RubricBundleJson.write(bundle).toString();
  }

  // El modelo elegido rige solo para generar; la nota la sigue poniendo el evaluador.
  private ModelInvocationResult ask(RubricAuthoringInput request, String system, String user) {
    return AuthoringModelScope.with(request.deploymentId(), () -> model.ask(system, user));
  }

  // La calibración compara la nota de referencia con la del evaluador: si la
  // pone el generador, que es otro modelo, difieren y la rúbrica recién creada
  // no calibra. Si el evaluador ubica el caso fuera de su nivel, el caso se arma
  // de nuevo; si no se logra o el evaluador falla, queda la nota del generador.
  private ObjectNode scored(ObjectNode node, ProposedGoldenCase item, Drafting context) {
    ObjectNode current = node;
    ProposedGoldenCase candidate = item;
    String level = item.targetLevel();
    for (int attempt = 1; attempt <= CASE_ATTEMPTS; attempt++) {
      Optional<Map<String, Integer>> scores = evaluatorScores(candidate, context);
      if (scores.isPresent()) {
        if (coherent(level, scores.get(), context.dimensions())) {
          current.set("reference_scores", mapper.valueToTree(scores.get()));
          neutralizeJustifications(current, scores.get().keySet(), level);
          return current;
        }
      } else if (coherent(level, candidate.referenceScores(), context.dimensions())) {
        return current;
      }
      Optional<ObjectNode> next = attempt < CASE_ATTEMPTS ? redrafted(level, context) : Optional.empty();
      Optional<ProposedGoldenCase> drafted = next.flatMap(redraft -> draftOf(level, redraft, context));
      if (drafted.isEmpty()) {
        break;
      }
      current = next.get();
      candidate = drafted.get();
    }
    LOG.warn("El evaluador no ubicó el caso {} en su nivel: queda la nota del generador", level);
    return coherent(level, candidate.referenceScores(), context.dimensions()) ? current : node;
  }

  private void neutralizeJustifications(ObjectNode node, Set<String> keys, String level) {
    ObjectNode reasons = mapper.createObjectNode();
    for (String key : keys) {
      reasons.put(key, "Puntaje asignado por el evaluador del curso para el nivel " + level + ".");
    }
    node.set("score_justifications", reasons);
  }

  private Optional<Map<String, Integer>> evaluatorScores(ProposedGoldenCase item, Drafting context) {
    try {
      // En la propuesta de rúbrica (modo A) no hay un desafío puntual
      // asociado; se evalúa sin enunciado.
      return Optional.of(scorer.score(context.dimensions(), null, item.transcript(), context.request().userPrompt()));
    } catch (InvalidAuthoringOutputException | InvalidModelResponseException | ModelTimeoutException
        | BudgetExceededException | FunctionModelNotAssignedException | IllegalStateException failure) {
      LOG.warn("El evaluador no pudo puntuar el caso {}: {}", item.targetLevel(), failure.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  private Optional<ObjectNode> redrafted(String level, Drafting context) {
    try {
      var reply = ask(context.request(), CASE, context.casePrompt() + "NIVEL: " + level + "\n");
      return Optional.of(goldenCase(level, json.modelObject(reply.text())));
    } catch (InvalidAuthoringOutputException | InvalidModelResponseException | ModelTimeoutException
        | BudgetExceededException | FunctionModelNotAssignedException | IllegalStateException failure) {
      return Optional.empty();
    }
  }

  // Un caso armado de nuevo pasa las mismas reglas que el primero: forma válida.
  private Optional<ProposedGoldenCase> draftOf(String level, ObjectNode node, Drafting context) {
    try {
      var item = new ProposedGoldenCase(level, mapper.convertValue(node.get("transcript"), TURNS),
          mapper.convertValue(node.get("reference_scores"), SCORES),
          mapper.convertValue(node.get("score_justifications"), REASONS));
      item.requireKeys(context.request().keys());
      return Optional.of(item);
    } catch (InvalidAuthoringOutputException | IllegalArgumentException invalid) {
      return Optional.empty();
    }
  }

  private ObjectNode goldenCase(String level, JsonNode reply) {
    ObjectNode item = mapper.createObjectNode();
    reply.properties().forEach(field -> item.set(field.getKey(), field.getValue()));
    item.put("level_hint", level);
    return item;
  }

  private static RubricBundle validated(ObjectNode root, RubricAuthoringInput request, String modelId) {
    try {
      return RubricBundleValidator.validateAgainst(root, request.dimensions(),
          new RubricBundle.Provenance(RubricAuthoringOrigin.AI_ASSISTED, GENERATOR_VERSION, modelId));
    } catch (InvalidRubricBundleException invalid) {
      var first = invalid.violations().getFirst();
      throw new InvalidAuthoringOutputException("bundle " + first.path() + " " + first.code(), invalid);
    }
  }

  private static void requireCoherent(ProposedGoldenCase item, RubricBundle bundle) {
    if (!coherent(item.targetLevel(), item.referenceScores(), bundle.dimensions())) {
      throw new InvalidAuthoringOutputException("case score out of its level");
    }
  }

  // La nota de cada dimensión cae en la franja del nivel pedido: por debajo
  // del medio (LOW), entre bajo y alto (MEDIUM) o por encima del medio (HIGH).
  private static boolean coherent(String level, Map<String, Integer> scores, List<RubricDimensionSpec> dimensions) {
    for (RubricDimensionSpec dimension : dimensions) {
      Integer score = scores.get(dimension.key());
      if (score == null || !inBand(level, score, dimension.anchors())) {
        return false;
      }
    }
    return true;
  }

  private static boolean inBand(String level, int score, RubricAnchors anchors) {
    return switch (level) {
      case "LOW" -> score < anchors.medium().referenceScore();
      case "HIGH" -> score > anchors.medium().referenceScore();
      default -> score > anchors.low().referenceScore() && score < anchors.high().referenceScore();
    };
  }

  /** Lo que comparten los casos de una propuesta.
   * @param request pedido del docente
   * @param dimensions rúbrica ya validada, con sus anclas
   * @param casePrompt datos y rúbrica para armar un caso */
  private record Drafting(RubricAuthoringInput request, List<RubricDimensionSpec> dimensions, String casePrompt) { }
}
