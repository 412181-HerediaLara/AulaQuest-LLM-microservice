package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AttemptScoreTest {
  private final Map<String, java.math.BigDecimal> weights =
      Map.of(
          "autonomy", new java.math.BigDecimal("30"),
          "clarity", new java.math.BigDecimal("25"),
          "progression", new java.math.BigDecimal("20"),
          "compliance", new java.math.BigDecimal("15"),
          "efficiency", new java.math.BigDecimal("10"));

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
    broken.put("efficiency", new java.math.BigDecimal("20"));

    assertThatThrownBy(() -> AttemptScore.of(scores(80, 60, 40, 100, 20), broken))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("100");
  }

  @Test
  @DisplayName("agregado ponderado correcto con 3 dimensiones y pesos que suman 100")
  void aggregatesThreeDimensionsCorrectly() {
    var customWeights = Map.of("dim1", new java.math.BigDecimal("50"), "dim2", new java.math.BigDecimal("30"), "dim3", new java.math.BigDecimal("20"));
    var customScores = Map.of("dim1", 80, "dim2", 90, "dim3", 70);

    // 80*0.5 + 90*0.3 + 70*0.2 = 40 + 27 + 14 = 81
    var score = AttemptScore.of(customScores, customWeights);
    assertThat(score.overall()).isEqualTo(81);
    assertThat(score.dimensions()).isEqualTo(customScores);
  }

  @Test
  @DisplayName("scores con una clave de más que weights -> IllegalArgumentException")
  void rejectsScoresWithExtraKey() {
    var customWeights = Map.of("dim1", new java.math.BigDecimal("60"), "dim2", new java.math.BigDecimal("40"));
    var customScores = Map.of("dim1", 80, "dim2", 90, "extra", 50);

    assertThatThrownBy(() -> AttemptScore.of(customScores, customWeights))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("scores con una clave menos que weights -> IllegalArgumentException")
  void rejectsScoresWithMissingKey() {
    var customWeights = Map.of("dim1", new java.math.BigDecimal("60"), "dim2", new java.math.BigDecimal("40"));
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
  @Test
  void aggregatesDecimalWeightsWithoutLosingPrecision() {
    var weights = java.util.Map.of(
        "dim1", new java.math.BigDecimal("12.50"),
        "dim2", new java.math.BigDecimal("12.50"),
        "dim3", new java.math.BigDecimal("12.50"),
        "dim4", new java.math.BigDecimal("12.50"),
        "dim5", new java.math.BigDecimal("50.00")
    );
    var scores = java.util.Map.of(
        "dim1", 90,
        "dim2", 70,
        "dim3", 80,
        "dim4", 60,
        "dim5", 100
    );
    
    AttemptScore attemptScore = AttemptScore.of(scores, weights);
    
    // (90 * 12.5) + (70 * 12.5) + (80 * 12.5) + (60 * 12.5) + (100 * 50) 
    // = 1125 + 875 + 1000 + 750 + 5000 = 8750. 8750 / 100 = 87.5 => 88 (HALF_UP)
    assertThat(attemptScore.overall()).isEqualTo(88);
    assertThat(attemptScore.dimensions().keySet()).containsExactlyInAnyOrder("dim1", "dim2", "dim3", "dim4", "dim5");
  }

  @Test
  void rejectsWeightsThatOnlySumToOneHundredWithDecimalsTruncatedToInt() {
    var weights = java.util.Map.of(
        "dim1", new java.math.BigDecimal("12.00"),
        "dim2", new java.math.BigDecimal("12.00"),
        "dim3", new java.math.BigDecimal("12.00"),
        "dim4", new java.math.BigDecimal("12.00"),
        "dim5", new java.math.BigDecimal("50.00")
    );
    var scores = java.util.Map.of(
        "dim1", 90,
        "dim2", 70,
        "dim3", 80,
        "dim4", 60,
        "dim5", 100
    );
    
    assertThatThrownBy(() -> AttemptScore.of(scores, weights))
        .isInstanceOf(IllegalArgumentException.class);
  }

}