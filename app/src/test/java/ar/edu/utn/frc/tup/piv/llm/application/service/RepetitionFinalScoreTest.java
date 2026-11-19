package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.Scoring;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule.Repetition;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** La calibración aplica también agreementFinal: la nota final de cada repetición sale de los pesos de la
 * rúbrica de la corrida, como en la evaluación de intentos. */
class RepetitionFinalScoreTest {
  private static final Map<String, BigDecimal> WEIGHTS = Map.of("clarity", BigDecimal.valueOf(60),
      "Autonomy", BigDecimal.valueOf(40));

  @Test
  void theFinalScoreIsTheWeightedAverageEvenIfTheKeysDifferInCase() {
    var scoring = new Scoring(Map.of(), WEIGHTS);

    assertThat(RepetitionFinalScore.of(scoring, Map.of("CLARITY", 90, "autonomy", 70))).isEqualTo(82);
  }

  @Test
  void theFixedDimensionsOfTheLegacyRubricAlsoHaveAFinalScore() {
    Map<Dimension, Integer> weights = new EnumMap<>(Dimension.class);
    Map<String, Integer> scores = new java.util.LinkedHashMap<>();
    for (Dimension dimension : Dimension.values()) {
      weights.put(dimension, 100 / Dimension.values().length);
      scores.put(dimension.name(), 80);
    }

    assertThat(RepetitionFinalScore.of(new Scoring(weights, Map.of()), scores)).isEqualTo(80);
  }

  @Test
  void withoutWeightsOrWithOtherDimensionsThereIsNoFinalScoreAndTheRuleComparesPerDimension() {
    assertThat(RepetitionFinalScore.of(null, Map.of("clarity", 90))).isNull();
    assertThat(RepetitionFinalScore.of(new Scoring(Map.of(), Map.of()), Map.of("clarity", 90))).isNull();
    assertThat(RepetitionFinalScore.of(new Scoring(Map.of(), WEIGHTS), Map.of("clarity", 90))).isNull();
  }

  @Test
  void twoRepetitionsThatAgreePerDimensionButNotOnTheFinalScoreEscalateInTheCalibrationToo() {
    var scoring = new Scoring(Map.of(), WEIGHTS);
    Map<String, Integer> first = Map.of("clarity", 90, "Autonomy", 90);
    Map<String, Integer> second = Map.of("clarity", 70, "Autonomy", 70);
    var rule = StagedScoringRule.defaults();

    var decision = rule.decide(List.of(new Repetition(first, RepetitionFinalScore.of(scoring, first)),
        new Repetition(second, RepetitionFinalScore.of(scoring, second))), 2);

    // Cada dimensión difiere 20 (dentro del umbral) pero las finales difieren 20 (> 10): hay que seguir.
    assertThat(decision).isInstanceOf(StagedScoringDecision.NeedMore.class);
  }

  @Test
  void theSameRepetitionsWithoutAFinalScoreWouldHaveBeenAcceptedAsInTheOldCalibration() {
    Map<String, Integer> first = Map.of("clarity", 90, "Autonomy", 90);
    Map<String, Integer> second = Map.of("clarity", 70, "Autonomy", 70);

    var decision = StagedScoringRule.defaults().decide(List.of(new Repetition(first, null),
        new Repetition(second, null)), 2);

    assertThat(decision).isInstanceOf(StagedScoringDecision.Scored.class);
  }
}
