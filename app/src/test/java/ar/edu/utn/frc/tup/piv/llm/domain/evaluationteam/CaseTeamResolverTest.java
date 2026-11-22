package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CaseTeamResolverTest {

  private static DimensionVerdict verdict(String key, EvaluationLevel level, int score) {
    return new DimensionVerdict(key, level, score, new TurnCitation(1, "cita " + key));
  }

  private static TeamEvaluation team(DimensionVerdict... verdicts) {
    return TeamEvaluation.of(List.of(verdicts));
  }

  @Test
  void whenAAndBAgreeOnLevelAWinsWithoutArbiter() {
    var a = team(verdict("autonomy", EvaluationLevel.HIGH, 90), verdict("clarity", EvaluationLevel.LOW, 20));
    var b = team(verdict("autonomy", EvaluationLevel.HIGH, 80), verdict("clarity", EvaluationLevel.LOW, 30));

    var outcomes = CaseTeamResolver.resolve(a, b, EvaluationArbiter.decide(
        EvaluationArbiter.disagreements(a, b, List.of()), Map.of()));

    assertThat(outcomes).extracting(TeamDimensionOutcome::resolution)
        .containsOnly(TeamResolution.AGREED);
    assertThat(outcomes).extracting(TeamDimensionOutcome::score).containsExactly(90, 20);
    assertThat(outcomes.get(0).arbiter()).isNull();
    assertThat(outcomes.get(0).b().score()).isEqualTo(80);
  }

  @Test
  void aDisagreementIsDecidedByTheArbiterCitingARuleAndTheChosenSideScores() {
    var a = team(verdict("autonomy", EvaluationLevel.HIGH, 90));
    var b = team(verdict("autonomy", EvaluationLevel.MEDIUM, 55));
    var rule = new ArbiterRule("rubrica", null, "ante la duda, el nivel inferior");
    var disagreements = EvaluationArbiter.disagreements(a, b, List.of(rule));

    var forB = CaseTeamResolver.resolve(a, b, EvaluationArbiter.decide(disagreements,
        Map.of("autonomy", new ArbiterDecision.Chosen(ArbiterSide.B, "rubrica"))));
    var forA = CaseTeamResolver.resolve(a, b, EvaluationArbiter.decide(disagreements,
        Map.of("autonomy", new ArbiterDecision.Chosen(ArbiterSide.A, "rubrica"))));

    assertThat(forB.get(0).resolution()).isEqualTo(TeamResolution.ARBITER_B);
    assertThat(forB.get(0).level()).isEqualTo(EvaluationLevel.MEDIUM);
    assertThat(forB.get(0).score()).isEqualTo(55);
    assertThat(forB.get(0).arbiter().rule()).isEqualTo("rubrica");
    assertThat(forA.get(0).resolution()).isEqualTo(TeamResolution.ARBITER_A);
    assertThat(forA.get(0).score()).isEqualTo(90);
  }

  @Test
  void anArbiterDoubtLeavesTheDimensionWithoutLevelNorScore() {
    var a = team(verdict("autonomy", EvaluationLevel.HIGH, 90));
    var b = team(verdict("autonomy", EvaluationLevel.LOW, 20));
    var disagreements = EvaluationArbiter.disagreements(a, b, List.of(new ArbiterRule("rubrica", null, "regla")));

    var outcomes = CaseTeamResolver.resolve(a, b, EvaluationArbiter.decide(disagreements,
        Map.of("autonomy", new ArbiterDecision.Doubt("ninguna regla resuelve"))));

    assertThat(outcomes.get(0).doubtful()).isTrue();
    assertThat(outcomes.get(0).level()).isNull();
    assertThat(outcomes.get(0).score()).isNull();
    assertThat(outcomes.get(0).arbiter().reason()).isEqualTo("ninguna regla resuelve");
    assertThat(outcomes.get(0).a().score()).isEqualTo(90);
  }

  @Test
  void aCitationOfAnUnknownRuleIsADoubtAndSoIsADisagreementWithoutRules() {
    var a = team(verdict("autonomy", EvaluationLevel.HIGH, 90));
    var b = team(verdict("autonomy", EvaluationLevel.LOW, 20));

    var invented = CaseTeamResolver.resolve(a, b, EvaluationArbiter.decide(
        EvaluationArbiter.disagreements(a, b, List.of(new ArbiterRule("rubrica", null, "regla"))),
        Map.of("autonomy", new ArbiterDecision.Chosen(ArbiterSide.A, "inventada"))));
    var withoutRules = CaseTeamResolver.resolve(a, b, EvaluationArbiter.decide(
        EvaluationArbiter.disagreements(a, b, List.of()), Map.of()));

    assertThat(invented.get(0).resolution()).isEqualTo(TeamResolution.DOUBT);
    assertThat(withoutRules.get(0).resolution()).isEqualTo(TeamResolution.DOUBT);
  }

  @Test
  void anIncompleteTeamReadsEachDimensionWithAAlone() {
    var a = team(verdict("autonomy", EvaluationLevel.HIGH, 90), verdict("clarity", EvaluationLevel.LOW, 20));

    var outcomes = CaseTeamResolver.soloA(a);

    assertThat(outcomes).extracting(TeamDimensionOutcome::resolution).containsOnly(TeamResolution.SOLO_A);
    assertThat(outcomes).extracting(TeamDimensionOutcome::score).containsExactly(90, 20);
    assertThat(outcomes.get(0).b()).isNull();
  }

  @Test
  void theReferenceLevelAndKeyAreAttachedWithoutChangingTheResolution() {
    var a = team(verdict("autonomy", EvaluationLevel.HIGH, 90));
    var outcome = CaseTeamResolver.soloA(a).get(0).with("AUTONOMY", EvaluationLevel.MEDIUM);

    assertThat(outcome.dimension()).isEqualTo("AUTONOMY");
    assertThat(outcome.referenceLevel()).isEqualTo(EvaluationLevel.MEDIUM);
    assertThat(outcome.resolution()).isEqualTo(TeamResolution.SOLO_A);
  }
}
