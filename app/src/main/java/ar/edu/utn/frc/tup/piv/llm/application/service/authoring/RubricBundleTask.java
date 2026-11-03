package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

/** Propuesta del modo A: una llamada arma los niveles de todas las dimensiones
 * y otra por caso, rotando bajo, medio y alto, arma la conversación con sus
 * notas. Todo pasa por el mismo validador que la confirmación. Solo propone. */
@Component
@DetailedPromptEnabled
public class RubricBundleTask implements AuthoringTask {
  /** Versión de las plantillas; viaja en la procedencia del bundle. */
  public static final String GENERATOR_VERSION = "rubric-bundle-v2";
  /** Plantilla de los niveles. */
  private static final String LEVELS = AuthoringPrompts.load("rubric-bundle-levels-system-v1.txt");
  /** Plantilla de un caso. */
  private static final String CASE = AuthoringPrompts.load("rubric-bundle-case-system-v2.txt");

  /** Modelo del asistente por el AI Gateway. */
  private final EvaluatorAuthoringModelPort model;
  /** JSON de entrada, salida y resultado. */
  private final AuthoringJson json;
  /** Constructor de nodos. */
  private final ObjectMapper mapper;

  /** @param modelParam modelo del asistente
   * @param mapperParam serializador JSON */
  public RubricBundleTask(EvaluatorAuthoringModelPort modelParam, ObjectMapper mapperParam) {
    this.model = modelParam;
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
    var levelsReply = model.ask(LEVELS, data);
    JsonNode levels = json.modelObject(levelsReply.text()).get("dimensions");
    ObjectNode root = mapper.createObjectNode();
    root.put("schema_version", RubricBundle.SCHEMA_VERSION);
    root.set("dimensions", levels);
    String rubric = AuthoringPrompts.delimit("rubrica", levels == null ? "[]" : levels.toString());
    ArrayNode cases = root.putArray("golden_cases");
    String modelId = levelsReply.model();
    for (int i = 0; i < request.caseCount(); i++) {
      String level = ProposedGoldenCase.LEVELS.get(i % ProposedGoldenCase.LEVELS.size());
      var reply = model.ask(CASE, data + rubric + "NIVEL: " + level + "\n");
      cases.add(goldenCase(level, json.modelObject(reply.text())));
      modelId = reply.model();
    }
    RubricBundle bundle = validated(root, request, modelId);
    bundle.goldenCases().forEach(c -> requireCoherent(c, bundle));
    return RubricBundleJson.write(bundle).toString();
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

  // La nota de cada dimensión cae en la franja del nivel pedido: por debajo
  // del medio (LOW), entre bajo y alto (MEDIUM) o por encima del medio (HIGH).
  private static void requireCoherent(ProposedGoldenCase item, RubricBundle bundle) {
    for (RubricDimensionSpec dimension : bundle.dimensions()) {
      RubricAnchors anchors = dimension.anchors();
      int score = item.referenceScores().get(dimension.key());
      boolean coherent = switch (item.targetLevel()) {
        case "LOW" -> score < anchors.medium().referenceScore();
        case "HIGH" -> score > anchors.medium().referenceScore();
        default -> score > anchors.low().referenceScore() && score < anchors.high().referenceScore();
      };
      if (!coherent) {
        throw new InvalidAuthoringOutputException("case score out of its level for " + dimension.key());
      }
    }
  }
}
