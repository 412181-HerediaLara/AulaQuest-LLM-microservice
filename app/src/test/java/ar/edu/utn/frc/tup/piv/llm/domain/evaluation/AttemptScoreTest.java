package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AttemptScoreTest {
  private final Map<String, Integer> weights =
      Map.of(
          "autonomy", 30,
          "clarity", 25,
          "progression", 20,
          "compliance", 15,
          "efficiency", 10);

  @Test
  void aggregatesWithTheRubricWeightsAndRoundsHalfUp() {
    var score = AttemptScore.of(scores(80, 60, 40, 100, 20), weights);

    // 80*.30 + 60*.25 + 40*.20 + 100*.15 + 20*.10 = 24 + 15 + 8 + 15 + 2
    assertThat(score.overall()).isEqualTo(64);
    assertThat(score.dimensions()).containsEntry("compliance", 100);
  }

  @Test
  void equalScoresAggregateToThatScoreWhateverTheWeights() {
    assertThat(AttemptScore.of(scores(71, 71, 71, 71, 71), weights).overall()).isEqualTo(71);
  }

  @Test
  void rejectsScoresOutsideZeroToOneHundredOrMissing() {
    assertThatThrownBy(() -> AttemptScore.of(scores(101, 60, 40, 100, 20), weights))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("autonomy");

    var missing = new LinkedHashMap<>(scores(80, 60, 40, 100, 20));
    missing.remove("efficiency");
    assertThatThrownBy(() -> AttemptScore.of(missing, weights))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsWeightsThatDoNotTotalOneHundred() {
    var broken = new LinkedHashMap<>(weights);
    broken.put("efficiency", 20);

    assertThatThrownBy(() -> AttemptScore.of(scores(80, 60, 40, 100, 20), broken))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("100");
  }

  @Test
  @DisplayName("agregado ponderado correcto con 3 dimensiones y pesos que suman 100")
  void aggregatesThreeDimensionsCorrectly() {
    var customWeights = Map.of("dim1", 50, "dim2", 30, "dim3", 20);
    var customScores = Map.of("dim1", 80, "dim2", 90, "dim3", 70);

    // 80*0.5 + 90*0.3 + 70*0.2 = 40 + 27 + 14 = 81
    var score = AttemptScore.of(customScores, customWeights);
    assertThat(score.overall()).isEqualTo(81);
    assertThat(score.dimensions()).isEqualTo(customScores);
  }

  @Test
  @DisplayName("scores con una clave de más que weights -> IllegalArgumentException")
  void rejectsScoresWithExtraKey() {
    var customWeights = Map.of("dim1", 60, "dim2", 40);
    var customScores = Map.of("dim1", 80, "dim2", 90, "extra", 50);

    assertThatThrownBy(() -> AttemptScore.of(customScores, customWeights))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("scores con una clave menos que weights -> IllegalArgumentException")
  void rejectsScoresWithMissingKey() {
    var customWeights = Map.of("dim1", 60, "dim2", 40);
    var customScores = Map.of("dim1", 80);

    assertThatThrownBy(() -> AttemptScore.of(customScores, customWeights))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static Map<String, Integer> scores(
      int autonomy, int clarity, int progression, int compliance, int efficiency) {
    Map<String, Integer> scores = new LinkedHashMap<>();
    scores.put("autonomy", autonomy);
    scores.put("clarity", clarity);
    scores.put("progression", progression);
    scores.put("compliance", compliance);
    scores.put("efficiency", efficiency);
    return scores;
  }
}
