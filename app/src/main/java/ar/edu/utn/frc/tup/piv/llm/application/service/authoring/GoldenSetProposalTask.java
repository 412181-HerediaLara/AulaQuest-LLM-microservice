package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Golden set asistido: una llamada por caso, rotando las anclas baja, media
 * y alta, con notas y justificaciones sugeridas por la IA. Solo propone. */
@Component
@DetailedPromptEnabled
public class GoldenSetProposalTask implements AuthoringTask {
  /** Versión de la plantilla; viaja en el resultado. */
  public static final String GENERATOR_VERSION = "golden-case-v2";
  /** Plantilla de sistema. */
  private static final String SYSTEM = AuthoringPrompts.load("golden-case-system-v2.txt");

  /** Modelo del asistente por el AI Gateway. */
  private final EvaluatorAuthoringModelPort model;
  /** JSON de entrada, salida y resultado. */
  private final AuthoringJson json;

  /** @param modelParam modelo del asistente
   * @param mapperParam serializador JSON */
  public GoldenSetProposalTask(EvaluatorAuthoringModelPort modelParam, ObjectMapper mapperParam) {
    this.model = modelParam;
    this.json = new AuthoringJson(mapperParam);
  }

  /** {@inheritDoc}. */
  @Override
  public AuthoringJobKind kind() {
    return AuthoringJobKind.GOLDEN_SET_PROPOSAL;
  }

  /** {@inheritDoc}. */
  @Override
  public String run(String input) {
    GoldenSetProposalInput request = json.read(input, GoldenSetProposalInput.class);
    String data = AuthoringPrompts.delimit("enunciado", request.challengeStatement())
        + AuthoringPrompts.delimit("prompt_docente", request.teacherPrompt())
        + AuthoringPrompts.delimit("rubrica", json.write(request.dimensions()))
        + "CLAVES: " + String.join(",", request.keys()) + "\n";
    List<ProposedGoldenCase> cases = new ArrayList<>();
    String modelId = null;
    for (int i = 0; i < request.count(); i++) {
      String level = ProposedGoldenCase.LEVELS.get(i % ProposedGoldenCase.LEVELS.size());
      var reply = model.ask(SYSTEM, data + "NIVEL: " + level + "\n");
      cases.add(parse(level, json.modelObject(reply.text())).requireKeys(request.keys()));
      modelId = reply.model();
    }
    return json.write(new GoldenSetProposalResult(request.challengeStatement(), request.externalChallengeId(),
        cases, new GoldenSetProposalResult.Provenance(GENERATOR_VERSION, modelId)));
  }

  private static ProposedGoldenCase parse(String level, JsonNode node) {
    return new ProposedGoldenCase(level, turns(node.get("transcript")), scores(node.get("reference_scores")),
        justifications(node.get("score_justifications")));
  }

  private static List<ProposedGoldenCase.Turn> turns(JsonNode items) {
    if (items == null || !items.isArray()) {
      throw new InvalidAuthoringOutputException("transcript must be an array");
    }
    List<ProposedGoldenCase.Turn> turns = new ArrayList<>();
    for (JsonNode item : items) {
      if (!item.isObject()) {
        throw new InvalidAuthoringOutputException("each turn must be an object");
      }
      turns.add(new ProposedGoldenCase.Turn(AuthoringJson.text(item, "role"), AuthoringJson.text(item, "content")));
    }
    return turns;
  }

  private static Map<String, Integer> scores(JsonNode node) {
    Map<String, Integer> scores = new LinkedHashMap<>();
    for (var entry : object(node, "reference_scores").properties()) {
      if (!entry.getValue().isIntegralNumber() || !entry.getValue().canConvertToInt()) {
        throw new InvalidAuthoringOutputException("reference_scores must be integers between 0 and 100");
      }
      scores.put(entry.getKey(), entry.getValue().intValue());
    }
    return scores;
  }

  private static Map<String, String> justifications(JsonNode node) {
    Map<String, String> reasons = new LinkedHashMap<>();
    for (var entry : object(node, "score_justifications").properties()) {
      reasons.put(entry.getKey(), entry.getValue().isTextual() ? entry.getValue().asText() : null);
    }
    return reasons;
  }

  private static JsonNode object(JsonNode node, String field) {
    if (node == null || !node.isObject()) {
      throw new InvalidAuthoringOutputException(field + " must be an object");
    }
    return node;
  }
}
