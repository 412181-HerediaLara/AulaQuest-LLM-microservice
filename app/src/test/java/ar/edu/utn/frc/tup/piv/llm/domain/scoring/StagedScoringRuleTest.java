package ar.edu.utn.frc.tup.piv.llm.domain.scoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ScoreMedian;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CaseStability;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.Doubtful;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.Insufficient;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.NeedMore;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.Scored;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule.Repetition;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StagedScoringRuleTest {
  private final StagedScoringRule rule = StagedScoringRule.defaults();

  private static Repetition rep(int finalScore, int a, int b) {
    return new Repetition(Map.of("A", a, "B", b), finalScore);
  }

  @Test
  void defaultsAreTheAdoptedOnes() {
    assertThat(rule).isEqualTo(new StagedScoringRule(2, 5, 10, 20, 20));
    assertThat(rule.isFixed()).isFalse();
  }

  @Test
  void firstBatchIsTheInitialCalls() {
    assertThat(rule.decide(List.of(), 0)).isEqualTo(new NeedMore(2));
    assertThat(rule.decide(List.of(rep(70, 70, 70)), 1)).isEqualTo(new NeedMore(1));
  }

  @Test
  void twoThatAgreeScoreWithTheirAverageAndDoNotEscalate() {
    var decision = rule.decide(List.of(rep(70, 70, 60), rep(75, 75, 65)), 2);

    assertThat(decision).isEqualTo(new Scored(73, Map.of("A", 73, "B", 63), 2, false));
  }

  @Test
  void twoThatDisagreeOnTheFinalScoreCompleteUpToTheMaximum() {
    assertThat(rule.decide(List.of(rep(50, 50, 50), rep(70, 70, 70)), 2)).isEqualTo(new NeedMore(3));
  }

  @Test
  void twoThatDisagreeOnADimensionCompleteUpToTheMaximum() {
    assertThat(rule.decide(List.of(rep(70, 50, 70), rep(70, 80, 70)), 2)).isEqualTo(new NeedMore(3));
  }

  @Test
  void agreementIsInclusive() {
    assertThat(rule.decide(List.of(rep(70, 60, 70), rep(80, 80, 70)), 2)).isInstanceOf(Scored.class);
  }

  @Test
  void afterEscalatingTheMedianOfFiveIsUsed() {
    var five = List.of(rep(52, 52, 50), rep(66, 66, 60), rep(58, 58, 55), rep(62, 62, 58), rep(60, 60, 52));

    var decision = rule.decide(five, 5);

    assertThat(decision).isEqualTo(new Scored(60, Map.of("A", 60, "B", 55), 5, true));
  }

  @Test
  void escalatesAndStaysDoubtfulWhenFiveStillSpreadMoreThanTheThreshold() {
    var five = List.of(rep(20, 20, 50), rep(80, 80, 50), rep(30, 30, 50), rep(70, 70, 50), rep(50, 50, 50));

    var decision = rule.decide(five, 5);

    assertThat(decision).isInstanceOf(Doubtful.class);
    var doubtful = (Doubtful) decision;
    assertThat(doubtful.repetitions()).isEqualTo(5);
    assertThat(doubtful.disagreeingDimensions()).containsExactly("A");
    assertThat(doubtful.dimensions()).containsEntry("A", 50);
    assertThat(doubtful.score()).isEqualTo(50);
  }

  @Test
  void doubtUsesTheSameCriterionAsTheCaseStability() {
    var reps = List.of(rep(50, 50, 50), rep(66, 66, 50), rep(58, 58, 50));
    var rule3 = new StagedScoringRule(2, 3, 10, 20, 15);

    assertThat(CaseStability.isUnstable(reps.stream().map(Repetition::dimensions).toList(), 15)).isTrue();
    assertThat(rule3.decide(reps, 3)).isInstanceOf(Doubtful.class);
    assertThat(new StagedScoringRule(2, 3, 10, 20, 16).decide(reps, 3)).isInstanceOf(Scored.class);
  }

  @Test
  void anInvalidRepetitionIsReplacedWhileCallsRemain() {
    assertThat(rule.decide(List.of(rep(70, 70, 70)), 2)).isEqualTo(new NeedMore(1));
    var decision = rule.decide(List.of(rep(70, 70, 70), rep(72, 72, 72)), 3);

    assertThat(decision).isEqualTo(new Scored(71, Map.of("A", 71, "B", 71), 3, true));
  }

  @Test
  void withLessThanTwoValidAndNoCallsLeftItIsInsufficient() {
    assertThat(rule.decide(List.of(rep(70, 70, 70)), 5)).isEqualTo(new Insufficient(1));
    assertThat(rule.decide(List.of(), 5)).isEqualTo(new Insufficient(0));
  }

  @Test
  void twoValidAfterFiveCallsStillScoresWithThemIfTheyAgree() {
    assertThat(rule.decide(List.of(rep(70, 70, 70), rep(72, 72, 72)), 5))
        .isEqualTo(new Scored(71, Map.of("A", 71, "B", 71), 5, true));
  }

  @Test
  void twoValidThatDisagreeAfterFiveCallsAreEvaluatedWithTheDoubtRule() {
    assertThat(rule.decide(List.of(rep(30, 30, 30), rep(70, 70, 70)), 5)).isInstanceOf(Doubtful.class);
  }

  @Test
  void fixedModeAlwaysMakesAllTheCallsFirst() {
    var fixed = StagedScoringRule.fixed(5, 15);

    assertThat(fixed.isFixed()).isTrue();
    assertThat(fixed.decide(List.of(), 0)).isEqualTo(new NeedMore(5));
  }

  @Test
  void fixedModeReproducesTheMedianOfFiveOfTheCurrentRule() {
    var fixed = StagedScoringRule.fixed(5, 15);
    List<Map<String, Integer>> dimensions = List.of(Map.of("A", 55, "B", 40), Map.of("A", 65, "B", 44),
        Map.of("A", 60, "B", 42), Map.of("A", 62, "B", 41), Map.of("A", 58, "B", 43));
    List<Repetition> reps = new ArrayList<>();
    dimensions.forEach(each -> reps.add(new Repetition(each, null)));

    var decision = (Scored) fixed.decide(reps, 5);

    assertThat(decision.dimensions()).isEqualTo(ScoreMedian.of(dimensions));
    assertThat(decision.score()).isNull();
    assertThat(decision.escalated()).isFalse();
  }

  @Test
  void fixedModeWithOneValidOfFiveStillScoresLikeTheCurrentRuleAndFailsWithNone() {
    var fixed = StagedScoringRule.fixed(5, 15);

    assertThat(fixed.decide(List.of(new Repetition(Map.of("A", 40), null)), 5))
        .isEqualTo(new Scored(null, Map.of("A", 40), 5, false));
    assertThat(fixed.decide(List.of(), 5)).isEqualTo(new Insufficient(0));
  }

  @Test
  void fixedModeFlagsTheUnstableCaseButKeepsItsMedian() {
    var fixed = StagedScoringRule.fixed(3, 15);
    var reps = List.of(new Repetition(Map.of("A", 20), null), new Repetition(Map.of("A", 80), null),
        new Repetition(Map.of("A", 50), null));

    var decision = (Doubtful) fixed.decide(reps, 3);

    assertThat(decision.dimensions()).containsEntry("A", 50);
    assertThat(decision.disagreeingDimensions()).containsExactly("A");
  }

  @Test
  void aSingleCallFixedRuleScoresWithIt() {
    assertThat(StagedScoringRule.fixed(1, 15).decide(List.of(new Repetition(Map.of("A", 33), null)), 1))
        .isEqualTo(new Scored(null, Map.of("A", 33), 1, false));
  }

  // Limitación documentada: la regla mide dispersión, no verdad. Un modelo bimodal que da 25 en las dos
  // primeras llamadas coincide consigo mismo y no escala, aunque la tercera hubiera dado 85.
  @Test
  void twoEqualCallsDoNotEscalateEvenIfTheModelIsBimodal() {
    var decision = rule.decide(List.of(rep(25, 25, 25), rep(25, 25, 25)), 2);

    assertThat(decision).isEqualTo(new Scored(25, Map.of("A", 25, "B", 25), 2, false));
  }

  @Test
  void repetitionsWithoutFinalScoreOnlyCompareDimensions() {
    var decision = rule.decide(List.of(new Repetition(Map.of("A", 50), null), new Repetition(Map.of("A", 60), null)), 2);

    assertThat(decision).isEqualTo(new Scored(null, Map.of("A", 55), 2, false));
  }

  @Test
  void rejectsIncoherentParameters() {
    assertThatThrownBy(() -> new StagedScoringRule(0, 5, 10, 20, 15)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new StagedScoringRule(6, 5, 10, 20, 15)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new StagedScoringRule(1, 5, 10, 20, 15)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new StagedScoringRule(2, 21, 10, 20, 15)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new StagedScoringRule(2, 5, -1, 20, 15)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new StagedScoringRule(2, 5, 10, 20, -1)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aCaseTheRuleWouldScoreFromItsFirstBatchIsNotDoubtfulForTheMetricEither() {
    // Dos repeticiones que difieren 18 en una dimensión: coinciden a 20 (la regla las da por firmes),
    // aunque 18 supere el umbral de duda de 15 que se aplica con todas las llamadas.
    var stored = List.of(Map.of("A", 60, "B", 60), Map.of("A", 78, "B", 60));

    assertThat(rule.decide(List.of(new Repetition(stored.get(0), null), new Repetition(stored.get(1), null)), 2))
        .isInstanceOf(Scored.class);
    assertThat(rule.isDoubtful(stored)).isFalse();
    assertThat(CaseStability.isUnstable(stored, 15)).isTrue();
  }

  @Test
  void aCaseThatEscalatedIsDoubtfulWhenTheSpreadPassesTheDoubtThreshold() {
    var stored = List.of(Map.of("A", 50), Map.of("A", 80), Map.of("A", 55), Map.of("A", 52), Map.of("A", 79));

    assertThat(rule.isDoubtful(stored)).isTrue();
  }

  @Test
  void aFixedRuleJudgesLikeTheStabilityRuleAlways() {
    var fixed = StagedScoringRule.fixed(5, 15);
    var stored = List.of(Map.of("A", 60), Map.of("A", 78));

    assertThat(fixed.isDoubtful(stored)).isTrue();
    assertThat(fixed.isDoubtful(List.of(Map.of("A", 60)))).isFalse();
    assertThat(fixed.isDoubtful(null)).isFalse();
  }

  @Test
  void theRuleAndTheMetricAgreeOnEverySetOfStoredRepetitions() {
    for (int spread = 0; spread <= 40; spread += 5) {
      var stored = List.of(Map.of("A", 50), Map.of("A", 50 + spread));
      // Lo guardado es un caso terminado: si dos coinciden se firmó con ellas; si no, ya se hicieron
      // todas las llamadas y quedaron esas dos válidas.
      int callsMade = spread <= 20 ? 2 : rule.maxCalls();
      boolean ruleDoubts = rule.decide(
          stored.stream().map(values -> new Repetition(values, null)).toList(), callsMade)
          instanceof Doubtful;
      assertThat(rule.isDoubtful(stored)).as("spread %s", spread).isEqualTo(ruleDoubts);
    }
  }

  @Test
  void theDoubtSpreadAndTheAgreementPerDimensionAreTheSameNumberSoWhatAgreesIsNeverDoubtful() {
    assertThat(StagedScoringRule.DEFAULT_DOUBT_SPREAD).isEqualTo(StagedScoringRule.DEFAULT_AGREEMENT_DIMENSION)
        .isEqualTo(20);
    // 18 puntos de diferencia por dimensión: coincide en la primera tanda y tampoco es inestable por métrica.
    var stored = List.of(Map.of("A", 60, "B", 70), Map.of("A", 78, "B", 70));

    assertThat(rule.isDoubtful(stored)).isFalse();
    assertThat(CaseStability.isUnstable(stored, StagedScoringRule.DEFAULT_DOUBT_SPREAD)).isFalse();
  }

  @Test
  void aDimensionSpreadOverTwentyAfterEscalatingIsDoubtfulBothInTheRuleAndInTheMetric() {
    var stored = List.of(Map.of("A", 50), Map.of("A", 72), Map.of("A", 55), Map.of("A", 51), Map.of("A", 52));

    assertThat(rule.isDoubtful(stored)).isTrue();
    assertThat(CaseStability.isUnstable(stored, StagedScoringRule.DEFAULT_DOUBT_SPREAD)).isTrue();
  }
}
