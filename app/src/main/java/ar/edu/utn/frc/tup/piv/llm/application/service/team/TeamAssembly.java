package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.AttemptScore;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.DoubtTeamEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterSide;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbitrationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.DimensionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamEvaluation;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule.Repetition;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Arma el resultado del equipo: la nota que se publica (la de A, con el lado
 * que eligió el árbitro donde difirieron), su justificación y, si la hay, la
 * duda con lo que dijo cada miembro. */
final class TeamAssembly {
  /** Por qué no hay lectura de B cuando B no respondió. */
  static final String B_UNAVAILABLE = "El segundo evaluador no respondió";
  /** Por qué se difiere cuando el equipo dejó una sola lectura. */
  static final String SINGLE_READING = "El equipo dejó una sola lectura: no alcanza para registrar la duda";
  /** Confianza cuando el equipo no estuvo completo: solo opinó A. */
  private static final BigDecimal SOLO_CONFIDENCE = new BigDecimal("0.50");
  /** Decimales de la confianza. */
  private static final int CONFIDENCE_SCALE = 2;

  private TeamAssembly() { }

  /** Lo que salió de A.
   * @param medians mediana de A por dimensión
   * @param finalScore nota final mediana de A, o nulo
   * @param repetitions repeticiones válidas de A
   * @param unstable dimensiones en que A no coincidió consigo mismo
   * @param doubtful si el escalonado declaró dudosa la nota de A */
  record Scoring(Map<String, Integer> medians, Integer finalScore, List<Repetition> repetitions,
      List<String> unstable, boolean doubtful) { }

  /** Lo que dijo cada miembro.
   * @param a veredicto representativo de A por dimensión
   * @param b evaluación de B, o nulo si no respondió
   * @param arbitration decisiones del árbitro, o nulo si no intervino
   * @param bFailed si B no respondió ni al reintentar: todo queda en duda */
  record Members(TeamEvaluation a, TeamEvaluation b, ArbitrationResult arbitration, boolean bFailed) {
    /** Miembros sin falla de B.
     * @param aParam veredicto de A
     * @param bParam evaluación de B, o nulo si no está asignado
     * @param arbitrationParam decisiones del árbitro, o nulo */
    Members(TeamEvaluation aParam, TeamEvaluation bParam, ArbitrationResult arbitrationParam) {
      this(aParam, bParam, arbitrationParam, false);
    }
  }

  /** Lo que se junta para armar el resultado.
   * @param rubric claves y pesos de la rúbrica
   * @param scoring lo que salió de A
   * @param members lo que dijo cada miembro */
  record Input(EvaluatorPrompt.Rendered rubric, Scoring scoring, Members members) { }

  static TeamResult assemble(Input input, ModelInvocationResult model, List<String> degraded) {
    Members members = input.members();
    Map<String, Integer> published = new LinkedHashMap<>(input.scoring().medians());
    Map<String, String> justifications = new LinkedHashMap<>();
    boolean fromB = false;
    for (String key : input.rubric().keys()) {
      DimensionVerdict verdict = members.a().verdicts().get(TeamScores.lower(key));
      if (choseB(members.arbitration(), key) && members.b() != null) {
        verdict = members.b().verdicts().get(TeamScores.lower(key));
        published.put(key, verdict.score());
        fromB = true;
      }
      justifications.put(key, "Turno " + verdict.citation().turnIndex() + ": «" + verdict.citation().text() + "»");
    }
    boolean unresolved = members.arbitration() != null && members.arbitration().hasDoubt();
    TeamResult.Doubt doubt = input.scoring().doubtful() || unresolved || members.bFailed() ? doubtOf(input) : null;
    return new TeamResult(published, fromB ? null : input.scoring().finalScore(),
        new TeamResult.Explanation(justifications, confidence(input, degraded)), model, doubt, degraded);
  }

  private static boolean choseB(ArbitrationResult arbitration, String key) {
    if (arbitration == null) {
      return false;
    }
    return arbitration.decisions().get(TeamScores.lower(key)) instanceof ArbiterDecision.Chosen chosen
        && chosen.side() == ArbiterSide.B;
  }

  private static List<String> doubtfulDimensions(Input input) {
    List<String> dimensions = new ArrayList<>();
    for (String key : input.rubric().keys()) {
      boolean spread = input.scoring().unstable().stream()
          .anyMatch(name -> TeamScores.lower(name).equals(TeamScores.lower(key)));
      ArbitrationResult arbitration = input.members().arbitration();
      boolean unresolved = arbitration != null && arbitration.doubtful().contains(TeamScores.lower(key));
      if (spread || unresolved || input.members().bFailed()) {
        dimensions.add(TeamScores.lower(key));
      }
    }
    return dimensions;
  }

  private static TeamResult.Doubt doubtOf(Input input) {
    Members members = input.members();
    List<String> dimensions = doubtfulDimensions(input);
    List<Repetition> repetitions = new ArrayList<>(input.scoring().repetitions());
    if (repetitions.size() < 2 && members.b() != null) {
      Map<String, Integer> scores = TeamScores.byRubricKey(input.rubric(), members.b());
      repetitions.add(new Repetition(scores, AttemptScore.of(scores, input.rubric().weights()).overall()));
    }
    if (repetitions.size() < EvaluationDoubt.MIN_REPETITIONS) {
      // Con la regla fija A puede dejar una sola lectura; si además B no respondió,
      // no hay dos lecturas que registrar en la duda. La nota de A sola no se publica:
      // el intento se difiere y el equipo se vuelve a correr.
      throw new TeamEvaluationException(TeamEvaluationException.Kind.UNAVAILABLE, SINGLE_READING, null);
    }
    Map<String, DoubtTeamEvidence.Dimension> team = new LinkedHashMap<>();
    for (String key : input.rubric().keys()) {
      team.put(TeamScores.lower(key), dimensionOf(members, TeamScores.lower(key)));
    }
    return new TeamResult.Doubt(repetitions, dimensions, new DoubtTeamEvidence(team));
  }

  private static DoubtTeamEvidence.Dimension dimensionOf(Members members, String key) {
    DoubtTeamEvidence.Side b = members.b() == null ? null : side(members.b().verdicts().get(key));
    DoubtTeamEvidence.Arbiter arbiter = members.bFailed()
        ? new DoubtTeamEvidence.Arbiter("DOUBT", null, B_UNAVAILABLE) : arbiterOf(members.arbitration(), key);
    return new DoubtTeamEvidence.Dimension(side(members.a().verdicts().get(key)), b, arbiter);
  }

  private static DoubtTeamEvidence.Side side(DimensionVerdict verdict) {
    return new DoubtTeamEvidence.Side(verdict.level().wire(), verdict.score(), verdict.citation().text());
  }

  private static DoubtTeamEvidence.Arbiter arbiterOf(ArbitrationResult arbitration, String key) {
    if (arbitration == null || !arbitration.decisions().containsKey(key)) {
      return null;
    }
    return switch (arbitration.decisions().get(key)) {
      case ArbiterDecision.Chosen chosen -> new DoubtTeamEvidence.Arbiter(chosen.side().name(), chosen.ruleId(),
          "Eligió el lado " + chosen.side());
      case ArbiterDecision.Doubt doubt -> new DoubtTeamEvidence.Arbiter("DOUBT", null, doubt.reason());
    };
  }

  // Sin equipo completo solo opinó A. Con B, la parte de las dimensiones en que
  // A y B coinciden de nivel.
  private static BigDecimal confidence(Input input, List<String> degraded) {
    Members members = input.members();
    if (members.b() == null || !degraded.isEmpty()) {
      return SOLO_CONFIDENCE;
    }
    int total = input.rubric().keys().size();
    long agreed = input.rubric().keys().stream()
        .filter(key -> members.a().verdicts().get(TeamScores.lower(key)).level()
            == members.b().verdicts().get(TeamScores.lower(key)).level())
        .count();
    return BigDecimal.valueOf(agreed).divide(BigDecimal.valueOf(total), CONFIDENCE_SCALE, RoundingMode.HALF_UP);
  }
}
