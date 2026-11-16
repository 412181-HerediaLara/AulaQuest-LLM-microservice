package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseScorer;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetScorePlan;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Component;

/** Golden set asistido: arma los vectores objetivo mixtos con {@link TargetScorePlan} y pide una
 * conversación por caso que muestre ese desempeño. La referencia es el objetivo (procedencia
 * TARGET), nunca lo que dice el modelo; el evaluador del curso solo pone el ensayo, aparte. Solo propone.
 * La generación de cada caso está en {@link GoldenCaseDrafter}, que también usa el copiloto. */
@Component
public class GoldenSetProposalTask implements AuthoringTask {
  /** Versión de la plantilla; viaja en el resultado. */
  public static final String GENERATOR_VERSION = "golden-case-v4";

  /** Modelo del asistente por el AI Gateway. */
  private final EvaluatorAuthoringModelPort model;
  /** Evaluador del curso, que pone el ensayo de cada caso. */
  private final ProposedCaseScorer scorer;
  /** Serializador de la entrada, la salida y el resultado. */
  private final ObjectMapper mapper;
  /** JSON de entrada, salida y resultado. */
  private final AuthoringJson json;

  /** @param modelParam modelo del asistente
   * @param scorerParam evaluador que hace el ensayo de cada caso
   * @param mapperParam serializador JSON */
  public GoldenSetProposalTask(
      EvaluatorAuthoringModelPort modelParam, ProposedCaseScorer scorerParam, ObjectMapper mapperParam) {
    this.model = modelParam;
    this.scorer = scorerParam;
    this.mapper = mapperParam;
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

  /** Propone los casos con la semilla que elige los vectores objetivo; los tests la fijan.
   * @param input entrada JSON de la propuesta
   * @param seed semilla de los vectores objetivo
   * @return el resultado JSON */
  String run(String input, long seed) {
    GoldenSetProposalInput request = json.read(input, GoldenSetProposalInput.class);
    String data = GoldenCaseDrafter.data(request.challengeStatement(), request.teacherPrompt(),
        json.write(request.dimensions()), request.keys());
    List<ProposedGoldenCase> cases = new ArrayList<>();
    String modelId = null;
    for (Map<String, Integer> target : TargetScorePlan.plan(request.keys(), request.count(), seed)) {
      var drafted = GoldenCaseDrafter.draft(mapper, model, data, target);
      cases.add(withRehearsal(drafted.drafted(), request));
      modelId = drafted.modelId();
    }
    return json.write(new GoldenSetProposalResult(request.challengeStatement(), request.externalChallengeId(),
        cases, new GoldenSetProposalResult.Provenance(GENERATOR_VERSION, modelId), request.rubricVersionId()));
  }

  // El ensayo del evaluador va aparte: no reemplaza ni completa la referencia.
  private ProposedGoldenCase withRehearsal(ProposedGoldenCase drafted, GoldenSetProposalInput request) {
    Map<String, Integer> rehearsal =
        scorer.score(request.dimensions(), request.challengeStatement(), drafted.transcript(), request.teacherPrompt());
    return new ProposedGoldenCase(drafted.targetLevel(), drafted.transcript(), drafted.referenceScores(),
        drafted.scoreJustifications(), rehearsal, drafted.referenceSource()).requireKeys(request.keys());
  }
}
