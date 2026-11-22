package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import java.util.ArrayList;
import java.util.List;

/** Resuelve un caso con la misma regla que el evaluador de intentos: si A y B
 * coinciden de nivel vale A; si no, decide el árbitro, que elige un lado o
 * declara duda. Nunca promedia. */
public final class CaseTeamResolver {
  private CaseTeamResolver() { }

  /** @param a evaluación de A
   * @param b evaluación de B, sobre las mismas dimensiones
   * @param arbitration decisiones del árbitro para las dimensiones en desacuerdo
   * @return el resultado por dimensión, en el orden de la rúbrica */
  public static List<TeamDimensionOutcome> resolve(
      TeamEvaluation a, TeamEvaluation b, ArbitrationResult arbitration) {
    List<TeamDimensionOutcome> outcomes = new ArrayList<>();
    for (String key : a.dimensions()) {
      DimensionVerdict verdictA = a.verdicts().get(key);
      DimensionVerdict verdictB = b.verdicts().get(key);
      ArbiterDecision decision = arbitration.decisions().get(key);
      outcomes.add(outcomeOf(verdictA, verdictB, decision));
    }
    return List.copyOf(outcomes);
  }

  /** @param a evaluación de A, con el equipo incompleto
   * @return una dimensión resuelta por A sola */
  public static List<TeamDimensionOutcome> soloA(TeamEvaluation a) {
    return a.verdicts().values().stream()
        .map(verdict -> new TeamDimensionOutcome(verdict.dimension(), TeamResolution.SOLO_A, verdict.level(),
            verdict.score(), MemberReading.of(verdict), null, null, null))
        .toList();
  }

  private static TeamDimensionOutcome outcomeOf(
      DimensionVerdict verdictA, DimensionVerdict verdictB, ArbiterDecision decision) {
    MemberReading readingA = MemberReading.of(verdictA);
    MemberReading readingB = MemberReading.of(verdictB);
    if (decision == null) {
      return new TeamDimensionOutcome(verdictA.dimension(), TeamResolution.AGREED, verdictA.level(),
          verdictA.score(), readingA, readingB, null, null);
    }
    ArbiterReading arbiter = ArbiterReading.of(decision);
    return switch (decision) {
      case ArbiterDecision.Doubt doubt -> new TeamDimensionOutcome(verdictA.dimension(), TeamResolution.DOUBT,
          null, null, readingA, readingB, arbiter, null);
      case ArbiterDecision.Chosen chosen -> chosen.side() == ArbiterSide.A
          ? new TeamDimensionOutcome(verdictA.dimension(), TeamResolution.ARBITER_A, verdictA.level(),
              verdictA.score(), readingA, readingB, arbiter, null)
          : new TeamDimensionOutcome(verdictA.dimension(), TeamResolution.ARBITER_B, verdictB.level(),
              verdictB.score(), readingA, readingB, arbiter, null);
    };
  }
}
