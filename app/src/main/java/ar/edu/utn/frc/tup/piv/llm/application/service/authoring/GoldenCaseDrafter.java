package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseScorer;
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

// Genera la conversación de UN caso para un puntaje objetivo (plantilla v5).
// Lo usan el golden set asistido (GoldenSetProposalTask, con el modelo
// GENERATOR) y la generación de casos del copiloto (con el modelo
// CALIBRATION_COPILOT): misma plantilla, mismos datos y misma regeneración.
// La referencia del caso es el objetivo (ProposedGoldenCase.TARGET_SOURCE),
// nunca el modelo ni el ensayo; el ensayo solo filtra: fuera de la tolerancia
// del veredicto D se regenera el caso.
/** Genera la conversación de un caso para un puntaje objetivo. */
public final class GoldenCaseDrafter {
  /** Plantilla de sistema. */
  private static final String SYSTEM = AuthoringPrompts.load("golden-case-system-v5.txt");

  /** Inicio de la nota de regeneración. */
  private static final String FEEDBACK_HEAD = "REINTENTO: la conversación anterior se leyó distinta del OBJETIVO. ";

  /** Modelo que escribe el caso, por el AI Gateway. */
  private final EvaluatorAuthoringModelPort model;
  /** Evaluador del curso, que pone el ensayo de cada caso. */
  private final ProposedCaseScorer scorer;
  /** JSON de la salida del modelo. */
  private final AuthoringJson json;
  /** Regeneraciones por caso fuera de tolerancia. */
  private final int maxRegenerations;
  /** Tolerancia del veredicto D: nota final del caso. */
  private final int caseFinalTolerance;
  /** Tolerancia del veredicto D: error por dimensión. */
  private final int dimensionTolerance;

  /** @param modelParam modelo que escribe el caso
   * @param scorerParam evaluador que hace el ensayo de cada caso
   * @param mapperParam serializador JSON
   * @param maxRegenerationsParam regeneraciones por caso
   * @param caseFinalToleranceParam tolerancia de la nota final del caso
   * @param dimensionToleranceParam tolerancia del error por dimensión */
  public GoldenCaseDrafter(EvaluatorAuthoringModelPort modelParam, ProposedCaseScorer scorerParam,
      ObjectMapper mapperParam, int maxRegenerationsParam, int caseFinalToleranceParam,
      int dimensionToleranceParam) {
    this.model = modelParam;
    this.scorer = scorerParam;
    this.json = new AuthoringJson(mapperParam);
    this.maxRegenerations = maxRegenerationsParam;
    this.caseFinalTolerance = caseFinalToleranceParam;
    this.dimensionTolerance = dimensionToleranceParam;
  }

  // Arma el bloque de datos del usuario, igual para todos los casos de una
  // misma propuesta.
  /**
   * @param statement enunciado del desafío, o vacío
   * @param teacherPrompt instrucciones del docente, o vacío
   * @param rubricJson rúbrica serializada
   * @param keys claves de la rúbrica, en orden
   * @return el texto de datos, sin la línea OBJETIVO
   */
  public static String data(String statement, String teacherPrompt, String rubricJson, List<String> keys) {
    return AuthoringPrompts.delimit("enunciado", statement)
        + AuthoringPrompts.delimit("prompt_docente", teacherPrompt)
        + AuthoringPrompts.delimit("rubrica", rubricJson)
        + "CLAVES: " + String.join(",", keys) + "\n";
  }

  /**
   * Con qué se ensaya el caso para saber si hay que regenerarlo.
   *
   * @param dimensions dimensiones de la rúbrica, con sus niveles
   * @param challengeStatement enunciado del desafío
   * @param teacherPrompt instrucciones del docente
   */
  public record Scoring(List<RubricDimensionSpec> dimensions, String challengeStatement, String teacherPrompt) {
  }

  /**
   * @param drafted caso elegido, con la referencia = objetivo
   * @param modelId modelo que respondió
   */
  public record Drafted(ProposedGoldenCase drafted, String modelId) {
  }

  // Genera el caso y, si el ensayo cae fuera de la tolerancia, lo regenera con
  // el mismo objetivo hasta maxRegenerations veces; gana el de menor desvío.
  // Cada intento es una llamada más al modelo, por el AI Gateway.
  /**
   * @param data bloque de datos de {@link #data}
   * @param target puntaje objetivo por clave
   * @param keys claves de la rúbrica, que el caso debe cubrir exactamente
   * @param scoring con qué se ensaya el caso para decidir si se regenera
   * @return el caso elegido y el modelo que respondió
   * @throws InvalidAuthoringOutputException si la primera respuesta no sirve
   */
  public Drafted draft(String data, Map<String, Integer> target, List<String> keys, Scoring scoring) {
    String base = data + "OBJETIVO: " + json.write(target) + "\n";
    Attempt best = attempt(target, keys, scoring, base);
    int attempts = 1;
    while (attempts <= maxRegenerations && best.deviation().outside()) {
      attempts++;
      Attempt next = tryAgain(target, keys, scoring, base + feedback(target, best));
      if (next != null && next.deviation().compareTo(best.deviation()) < 0) {
        best = next;
      }
    }
    var chosen = best.proposed();
    var generation = new ProposedGoldenCase.Generation(attempts, best.deviation().outside());
    return new Drafted(new ProposedGoldenCase(chosen.targetLevel(), chosen.transcript(), chosen.referenceScores(),
        chosen.scoreJustifications(), chosen.rehearsalScores(), chosen.referenceSource(), generation),
        best.modelId());
  }

  // Una regeneración con salida inválida no pierde el caso ya generado.
  private Attempt tryAgain(Map<String, Integer> target, List<String> keys, Scoring scoring, String user) {
    try {
      return attempt(target, keys, scoring, user);
    } catch (InvalidAuthoringOutputException invalid) {
      return null;
    }
  }

  private Attempt attempt(Map<String, Integer> target, List<String> keys, Scoring scoring, String user) {
    var reply = model.ask(SYSTEM, user);
    ProposedGoldenCase proposed = withRehearsal(parse(target, json.modelObject(reply.text())), keys, scoring);
    return new Attempt(proposed, deviation(scoring.dimensions(), target, proposed.rehearsalScores()),
        reply.model());
  }

  // El ensayo del evaluador va aparte: no reemplaza ni completa la referencia.
  private ProposedGoldenCase withRehearsal(ProposedGoldenCase drafted, List<String> keys, Scoring scoring) {
    Map<String, Integer> rehearsal = scorer.score(scoring.dimensions(), scoring.challengeStatement(),
        drafted.transcript(), scoring.teacherPrompt());
    return new ProposedGoldenCase(drafted.targetLevel(), drafted.transcript(), drafted.referenceScores(),
        drafted.scoreJustifications(), rehearsal, drafted.referenceSource(), null).requireKeys(keys);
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
