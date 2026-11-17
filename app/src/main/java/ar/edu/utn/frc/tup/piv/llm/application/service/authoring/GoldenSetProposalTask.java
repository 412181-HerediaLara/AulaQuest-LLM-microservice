package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationVerdictProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.GoldenSetProposalProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseScorer;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetScorePlan;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Component;

/** Golden set asistido: arma los vectores objetivo mixtos con {@link
 * TargetScorePlan} y pide una conversación por caso. La referencia es el
 * objetivo (TARGET), nunca el modelo ni el ensayo; el ensayo solo filtra: fuera
 * de la tolerancia del veredicto D se regenera el caso. Solo propone. */
@Component
public final class GoldenSetProposalTask implements AuthoringTask {
  /** Versión de la plantilla; viaja en el resultado. */
  public static final String GENERATOR_VERSION = "golden-case-v5";
  /** Plantilla de sistema. */
  private static final String SYSTEM = AuthoringPrompts.load("golden-case-system-v5.txt");

  /** Inicio de la nota de regeneración. */
  private static final String FEEDBACK_HEAD = "REINTENTO: la conversación anterior se leyó distinta del OBJETIVO. ";

  /** Modelo del asistente por el AI Gateway. */
  private final EvaluatorAuthoringModelPort model;
  /** Evaluador del curso, que pone el ensayo de cada caso. */
  private final ProposedCaseScorer scorer;
  /** JSON de entrada, salida y resultado. */
  private final AuthoringJson json;
  /** Regeneraciones por caso fuera de tolerancia. */
  private final int maxRegenerations;
  /** Tolerancia del veredicto D: nota final del caso. */
  private final int caseFinalTolerance;
  /** Tolerancia del veredicto D: error por dimensión. */
  private final int dimensionTolerance;

  /** @param modelParam modelo del asistente
   * @param scorerParam evaluador que hace el ensayo de cada caso
   * @param mapperParam serializador JSON
   * @param proposalParam regeneraciones por caso
   * @param verdictParam tolerancias del veredicto D */
  public GoldenSetProposalTask(EvaluatorAuthoringModelPort modelParam, ProposedCaseScorer scorerParam,
      ObjectMapper mapperParam, GoldenSetProposalProperties proposalParam, CalibrationVerdictProperties verdictParam) {
    this.model = modelParam;
    this.scorer = scorerParam;
    this.json = new AuthoringJson(mapperParam);
    this.maxRegenerations = proposalParam.maxRegenerations();
    this.caseFinalTolerance = verdictParam.maxCaseFinalError();
    this.dimensionTolerance = verdictParam.maxDimensionError();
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
      Attempt best = generate(request, data, target);
      cases.add(best.proposed());
      modelId = best.modelId();
    }
    return json.write(new GoldenSetProposalResult(request.challengeStatement(), request.externalChallengeId(),
        cases, new GoldenSetProposalResult.Provenance(GENERATOR_VERSION, modelId), request.rubricVersionId()));
  }

  // Genera el caso y, si el ensayo cae fuera de la tolerancia, lo regenera con
  // el mismo objetivo hasta maxRegenerations veces; gana el de menor desvío.
  // Cada intento es una llamada más al modelo del generador, por el AI Gateway.
  private Attempt generate(GoldenSetProposalInput request, String data, Map<String, Integer> target) {
    String base = data + "OBJETIVO: " + json.write(target) + "\n";
    Attempt best = attempt(request, target, base);
    int attempts = 1;
    while (attempts <= maxRegenerations && best.deviation().outside()) {
      attempts++;
      Attempt next = tryAgain(request, target, base + feedback(target, best));
      if (next != null && next.deviation().compareTo(best.deviation()) < 0) {
        best = next;
      }
    }
    var generation = new ProposedGoldenCase.Generation(attempts, best.deviation().outside());
    var chosen = best.proposed();
    return new Attempt(new ProposedGoldenCase(chosen.targetLevel(), chosen.transcript(), chosen.referenceScores(),
        chosen.scoreJustifications(), chosen.rehearsalScores(), chosen.referenceSource(), generation),
        best.deviation(), best.modelId());
  }

  // Una regeneración con salida inválida no pierde el caso ya generado.
  private Attempt tryAgain(GoldenSetProposalInput request, Map<String, Integer> target, String user) {
    try {
      return attempt(request, target, user);
    } catch (InvalidAuthoringOutputException invalid) {
      return null;
    }
  }

  private Attempt attempt(GoldenSetProposalInput request, Map<String, Integer> target, String user) {
    var reply = model.ask(SYSTEM, user);
    ProposedGoldenCase proposed = withRehearsal(parse(target, json.modelObject(reply.text())), request);
    return new Attempt(proposed, deviation(request.dimensions(), target, proposed.rehearsalScores()),
        reply.model());
  }

  // Cuánto se alejó el ensayo del objetivo: nota final ponderada y peor
  // dimensión, contra las tolerancias del veredicto D. Sin ensayo no hay señal.
  private Deviation deviation(List<RubricDimensionSpec> dimensions, Map<String, Integer> target,
      Map<String, Integer> rehearsal) {
    if (rehearsal.isEmpty()) {
      return new Deviation(BigDecimal.ZERO, 0, false);
    }
    BigDecimal finalGap = BigDecimal.ZERO;
    int worst = 0;
    for (RubricDimensionSpec dimension : dimensions) {
      int gap = rehearsal.get(dimension.key()) - target.get(dimension.key());
      worst = Math.max(worst, Math.abs(gap));
      finalGap = finalGap.add(dimension.weight().movePointLeft(2).multiply(BigDecimal.valueOf(gap)));
    }
    BigDecimal finalError = finalGap.abs();
    boolean beyondFinal = finalError.compareTo(BigDecimal.valueOf(caseFinalTolerance)) > 0;
    return new Deviation(finalError, worst, beyondFinal || worst > dimensionTolerance);
  }

  // Nota para el modelo: en qué dimensiones el ensayo quedó por encima o por
  // debajo del objetivo, y por cuánto.
  private static String feedback(Map<String, Integer> target, Attempt previous) {
    List<String> parts = new ArrayList<>();
    parts.add(FEEDBACK_HEAD);
    Map<String, Integer> rehearsal = previous.proposed().rehearsalScores();
    for (var entry : target.entrySet()) {
      int gap = rehearsal.get(entry.getKey()) - entry.getValue();
      if (gap != 0) {
        parts.add(entry.getKey() + (gap > 0 ? ": quedó por encima en " : ": quedó por debajo en ")
            + Math.abs(gap) + "; ");
      }
    }
    parts.add("escribí una conversación nueva que muestre el OBJETIVO en cada dimensión.\n");
    return String.join("", parts);
  }

  // La referencia es el objetivo; las notas que devuelva el modelo no se
  // leen.
  private static ProposedGoldenCase parse(Map<String, Integer> target, JsonNode node) {
    return new ProposedGoldenCase(TargetScorePlan.levelOf(target), turns(node.get("transcript")), target,
        justifications(node.get("score_justifications")), Map.of(), ProposedGoldenCase.TARGET_SOURCE, null);
  }

  // El ensayo del evaluador va aparte: no reemplaza ni completa la referencia.
  private ProposedGoldenCase withRehearsal(ProposedGoldenCase drafted, GoldenSetProposalInput request) {
    Map<String, Integer> rehearsal =
        scorer.score(request.dimensions(), request.challengeStatement(), drafted.transcript(), request.teacherPrompt());
    return new ProposedGoldenCase(drafted.targetLevel(), drafted.transcript(), drafted.referenceScores(),
        drafted.scoreJustifications(), rehearsal, drafted.referenceSource(), null).requireKeys(request.keys());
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

  // Un intento: el caso con su ensayo, qué tan lejos quedó del objetivo y el modelo.
  private record Attempt(ProposedGoldenCase proposed, Deviation deviation, String modelId) { }

  // Desvío del ensayo respecto del objetivo; menor es mejor (primero la nota final).
  private record Deviation(BigDecimal finalError, int worstDimension, boolean outside) implements Comparable<Deviation> {
    @Override
    public int compareTo(Deviation other) {
      int byFinal = finalError.compareTo(other.finalError);
      return byFinal != 0 ? byFinal : Integer.compare(worstDimension, other.worstDimension);
    }
  }
}
