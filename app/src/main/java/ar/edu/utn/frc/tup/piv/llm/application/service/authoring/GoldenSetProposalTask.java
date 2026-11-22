package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationVerdictProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.GoldenSetProposalProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.GoldenSetCoverageException;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseScorer;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetLevelCoverage;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetMode;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetScorePlan;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Component;

/** Golden set asistido: arma los vectores objetivo mixtos con {@link
 * TargetScorePlan} y pide una conversación por caso. La referencia es el
 * objetivo (TARGET), nunca el modelo ni el ensayo; el ensayo solo filtra: fuera
 * de la tolerancia del veredicto D se regenera el caso. Solo propone. La
 * generación de cada caso (plantillas v5 y v6, ensayo y regeneración) está en
 * {@link GoldenCaseDrafter}, que también usa el copiloto. */
@Component
public final class GoldenSetProposalTask implements AuthoringTask {
  /** Versión de la plantilla; viaja en el resultado. */
  public static final String GENERATOR_VERSION = GoldenCaseDrafter.VERSION_EXACT;

  /** Cómo se fija el objetivo de cada dimensión. */
  private final TargetMode targetMode;
  /** Genera cada caso con el modelo del asistente. */
  private final GoldenCaseDrafter drafter;
  /** JSON de entrada, salida y resultado. */
  private final AuthoringJson json;

  /** @param modelParam modelo del asistente
   * @param scorerParam evaluador que hace el ensayo de cada caso
   * @param mapperParam serializador JSON
   * @param proposalParam regeneraciones por caso
   * @param verdictParam tolerancias del veredicto D */
  public GoldenSetProposalTask(EvaluatorAuthoringModelPort modelParam, ProposedCaseScorer scorerParam,
      ObjectMapper mapperParam, GoldenSetProposalProperties proposalParam, CalibrationVerdictProperties verdictParam) {
    this.drafter = new GoldenCaseDrafter(modelParam, scorerParam, mapperParam,
        new GoldenCaseDrafter.Options(proposalParam.maxRegenerations(), verdictParam.maxCaseFinalError(),
            verdictParam.maxDimensionError(), proposalParam.rehearsalRepetitions(), proposalParam.targetMode()));
    this.targetMode = proposalParam.targetMode();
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

  // Cada criterio necesita dos casos por nivel con sus propias anclas
  // (decisión 13). El plan de niveles ya lo cumple con seis casos; si el
  // borrador se aparta de los objetivos, la propuesta no se entrega.
  private static void requireLevelCoverage(GoldenSetProposalInput request, List<ProposedGoldenCase> cases) {
    Map<String, List<Integer>> anchors = anchorsByKey(request);
    List<BundleViolation> gaps = GoldenSetLevelCoverage.issues(cases.size(),
        cases.stream().map(ProposedGoldenCase::referenceScores).toList(), anchors).stream()
        .filter(issue -> !GoldenSetLevelCoverage.isWarning(issue))
        .toList();
    if (!gaps.isEmpty()) {
      throw new GoldenSetCoverageException(gaps);
    }
  }

  // Las notas de las anclas de cada dimensión del docente: con ellas se arman los
  // objetivos y con ellas mismas se comprueba la cobertura.
  private static Map<String, List<Integer>> anchorsByKey(GoldenSetProposalInput request) {
    Map<String, List<Integer>> anchors = new LinkedHashMap<>();
    request.dimensions().forEach(dimension -> anchors.put(dimension.key(), dimension.anchors().scores()));
    return anchors;
  }

  // La semilla elige los vectores objetivo; los tests la fijan.
  String run(String input, long seed) {
    GoldenSetProposalInput request = json.read(input, GoldenSetProposalInput.class);
    String data = GoldenCaseDrafter.data(request.challengeStatement(), request.teacherPrompt(),
        json.write(request.dimensions()), request.keys());
    var scoring = new GoldenCaseDrafter.Scoring(request.dimensions(), request.challengeStatement(),
        request.teacherPrompt());
    List<ProposedGoldenCase> cases = new ArrayList<>();
    String modelId = null;
    List<Map<String, Integer>> targets = targetMode == TargetMode.LEVELS
        ? TargetScorePlan.planLevels(request.keys(), request.count(), seed, anchorsByKey(request))
        : TargetScorePlan.plan(request.keys(), request.count(), seed);
    for (Map<String, Integer> target : targets) {
      var best = drafter.draft(data, target, request.keys(), scoring);
      cases.add(best.drafted());
      modelId = best.modelId();
    }
    requireLevelCoverage(request, cases);
    return json.write(new GoldenSetProposalResult(request.challengeStatement(), request.externalChallengeId(),
        cases, new GoldenSetProposalResult.Provenance(drafter.generatorVersion(), modelId), request.rubricVersionId()));
  }
}
