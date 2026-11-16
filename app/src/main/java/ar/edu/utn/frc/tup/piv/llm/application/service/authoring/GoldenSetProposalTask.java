package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseScorer;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetScorePlan;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Component;

/** Golden set asistido: arma los vectores objetivo mixtos con {@link
 * TargetScorePlan} y pide una conversación por caso que muestre ese desempeño.
 * La referencia es el objetivo (procedencia TARGET), nunca lo que dice el
 * modelo; el evaluador del curso solo pone el ensayo, aparte. Solo propone. */
@Component
public final class GoldenSetProposalTask implements AuthoringTask {
  /** Versión de la plantilla; viaja en el resultado. */
  public static final String GENERATOR_VERSION = "golden-case-v4";
  /** Plantilla de sistema. */
  private static final String SYSTEM = AuthoringPrompts.load("golden-case-system-v4.txt");

  /** Modelo del asistente por el AI Gateway. */
  private final EvaluatorAuthoringModelPort model;
  /** Evaluador del curso, que pone el ensayo de cada caso. */
  private final ProposedCaseScorer scorer;
  /** JSON de entrada, salida y resultado. */
  private final AuthoringJson json;

  /** @param modelParam modelo del asistente
   * @param scorerParam evaluador que hace el ensayo de cada caso
   * @param mapperParam serializador JSON */
  public GoldenSetProposalTask(
      EvaluatorAuthoringModelPort modelParam, ProposedCaseScorer scorerParam, ObjectMapper mapperParam) {
    this.model = modelParam;
    this.scorer = scorerParam;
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
    return run(input, ThreadLocalRandom.current().nextLong());
  }

  // La semilla elige los vectores objetivo; los tests la fijan.
  String run(String input, long seed) {
    GoldenSetProposalInput request = json.read(input, GoldenSetProposalInput.class);
    String data = AuthoringPrompts.delimit("enunciado", request.challengeStatement())
        + AuthoringPrompts.delimit("prompt_docente", request.teacherPrompt())
        + AuthoringPrompts.delimit("rubrica", json.write(request.dimensions()))
        + "CLAVES: " + String.join(",", request.keys()) + "\n";
    List<ProposedGoldenCase> cases = new ArrayList<>();
    String modelId = null;
    for (Map<String, Integer> target : TargetScorePlan.plan(request.keys(), request.count(), seed)) {
      var reply = model.ask(SYSTEM, data + "OBJETIVO: " + json.write(target) + "\n");
      cases.add(withRehearsal(parse(target, json.modelObject(reply.text())), request));
      modelId = reply.model();
    }
    return json.write(new GoldenSetProposalResult(request.challengeStatement(), request.externalChallengeId(),
        cases, new GoldenSetProposalResult.Provenance(GENERATOR_VERSION, modelId), request.rubricVersionId()));
  }

  // La referencia es el objetivo; las notas que pudiera devolver el modelo no se leen.
  private static ProposedGoldenCase parse(Map<String, Integer> target, JsonNode node) {
    return new ProposedGoldenCase(TargetScorePlan.levelOf(target), turns(node.get("transcript")), target,
        justifications(node.get("score_justifications")), Map.of(), ProposedGoldenCase.TARGET_SOURCE);
  }

  // El ensayo del evaluador va aparte: no reemplaza ni completa la referencia.
  private ProposedGoldenCase withRehearsal(ProposedGoldenCase drafted, GoldenSetProposalInput request) {
    Map<String, Integer> rehearsal =
        scorer.score(request.dimensions(), request.challengeStatement(), drafted.transcript(), request.teacherPrompt());
    return new ProposedGoldenCase(drafted.targetLevel(), drafted.transcript(), drafted.referenceScores(),
        drafted.scoreJustifications(), rehearsal, drafted.referenceSource()).requireKeys(request.keys());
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
