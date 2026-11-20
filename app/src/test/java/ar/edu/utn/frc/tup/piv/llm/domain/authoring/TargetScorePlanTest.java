package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Vectores objetivo: mixtos, dentro de bandas, sin repetidos y deterministas. */
class TargetScorePlanTest {
  private static final List<String> KEYS = List.of("autonomia", "claridad", "progresion");

  private static boolean inBand(int score) {
    return (score >= 15 && score <= 35) || (score >= 45 && score <= 65) || (score >= 75 && score <= 95);
  }

  @Test
  void everyScoreFallsInsideALowMediumOrHighBand() {
    var plan = TargetScorePlan.plan(KEYS, 5, 7L);

    assertThat(plan).hasSize(5);
    for (Map<String, Integer> vector : plan) {
      assertThat(vector.keySet()).containsExactlyElementsOf(KEYS);
      assertThat(vector.values()).allSatisfy(score -> assertThat(score).isBetween(15, 95));
      assertThat(vector.values()).allSatisfy(score -> assertThat(inBand(score)).isTrue());
    }
  }

  @Test
  void eachDimensionCoversLowMediumAndHighAcrossDifferentCases() {
    var plan = TargetScorePlan.plan(KEYS, 3, 11L);

    for (String key : KEYS) {
      Set<Integer> bands = new HashSet<>();
      for (Map<String, Integer> vector : plan) {
        int score = vector.get(key);
        bands.add(score <= 35 ? 0 : score <= 65 ? 1 : 2);
      }
      assertThat(bands).as(key).containsExactlyInAnyOrder(0, 1, 2);
    }
  }

  @Test
  void noTwoCasesShareTheSameVector() {
    var plan = TargetScorePlan.plan(List.of("a", "b"), 60, 99L);

    assertThat(new HashSet<>(plan)).hasSize(60);
  }

  @Test
  void theSameSeedGivesTheSameVectorsAndADifferentSeedGivesOthers() {
    var first = TargetScorePlan.plan(KEYS, 5, 1234L);
    var again = TargetScorePlan.plan(KEYS, 5, 1234L);
    var other = TargetScorePlan.plan(KEYS, 5, 4321L);

    assertThat(again).isEqualTo(first);
    assertThat(other).isNotEqualTo(first);
  }

  @Test
  void aSingleCaseIsValid() {
    var plan = TargetScorePlan.plan(KEYS, 1, 5L);

    assertThat(plan).hasSize(1);
    assertThat(plan.get(0).keySet()).containsExactlyElementsOf(KEYS);
    assertThat(plan.get(0).values()).allSatisfy(score -> assertThat(inBand(score)).isTrue());
  }

  @Test
  void aSingleDimensionWithItsFullCapacityStillFillsEveryDistinctValue() {
    var plan = TargetScorePlan.plan(List.of("solo"), 63, 17L);

    assertThat(new HashSet<>(plan)).hasSize(63);
  }

  @Test
  void asking_for_more_vectors_than_the_distinct_space_is_rejected() {
    assertThatThrownBy(() -> TargetScorePlan.plan(List.of("solo"), 64, 17L))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theCountMustBeAtLeastOne() {
    assertThatThrownBy(() -> TargetScorePlan.plan(KEYS, 0, 1L)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void keysMustExistAndNotRepeat() {
    assertThatThrownBy(() -> TargetScorePlan.plan(List.of(), 3, 1L)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TargetScorePlan.plan(List.of("a", "a"), 3, 1L))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TargetScorePlan.plan(List.of(" "), 3, 1L)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void levelOfIsALabelFromTheMeanAndRejectsAnEmptyVector() {
    assertThat(TargetScorePlan.levelOf(Map.of("a", 20, "b", 30))).isEqualTo("LOW");
    assertThat(TargetScorePlan.levelOf(Map.of("a", 50, "b", 60))).isEqualTo("MEDIUM");
    assertThat(TargetScorePlan.levelOf(Map.of("a", 80, "b", 90))).isEqualTo("HIGH");
    assertThatThrownBy(() -> TargetScorePlan.levelOf(Map.of())).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void levelsPlanUsesOnlyTheAnchorScoresOfTheThreeLevels() {
    var plan = TargetScorePlan.planLevels(KEYS, 5, 7L);

    assertThat(plan).hasSize(5);
    for (Map<String, Integer> vector : plan) {
      assertThat(vector.keySet()).containsExactlyElementsOf(KEYS);
      assertThat(vector.values()).allSatisfy(score -> assertThat(score).isIn(25, 60, 90));
    }
  }

  @Test
  void levelsPlanMixesTheLevelsOfEachDimensionAcrossCasesAndNeverRepeatsAVector() {
    var plan = TargetScorePlan.planLevels(KEYS, 3, 11L);

    for (String key : KEYS) {
      assertThat(plan.stream().map(vector -> vector.get(key)).collect(java.util.stream.Collectors.toSet()))
          .containsExactlyInAnyOrder(25, 60, 90);
    }
    assertThat(new HashSet<>(plan)).hasSize(3);
    assertThat(new HashSet<>(TargetScorePlan.planLevels(KEYS, 5, 3L))).hasSize(5);
  }

  @Test
  void sixCasesHaveTwoOfEachLevelForEveryCriterion() {
    var plan = TargetScorePlan.planLevels(KEYS, 6, 99L);
    for (String key : KEYS) {
      for (int anchor : List.of(25, 60, 90)) {
        assertThat(plan.stream().filter(caseScores -> caseScores.get(key) == anchor)).hasSize(2);
      }
    }
    assertThat(plan).isEqualTo(TargetScorePlan.planLevels(KEYS, 6, 99L));
  }

  @Test
  void levelsPlanIsDeterministicForTheSameSeed() {
    assertThat(TargetScorePlan.planLevels(KEYS, 5, 99L)).isEqualTo(TargetScorePlan.planLevels(KEYS, 5, 99L));
    assertThat(TargetScorePlan.planLevels(KEYS, 5, 1L)).isNotEqualTo(TargetScorePlan.planLevels(KEYS, 5, 2L));
  }

  @Test
  void levelsPlanRepeatsVectorsOnlyWhenThereAreMoreCasesThanPossibleVectors() {
    var single = TargetScorePlan.planLevels(List.of("unica"), 5, 5L);

    assertThat(single).hasSize(5);
    assertThat(single.stream().map(vector -> vector.get("unica")).distinct()).containsExactlyInAnyOrder(25, 60, 90);
  }

  @Test
  void levelsPlanRejectsBadKeysAndCounts() {
    assertThatThrownBy(() -> TargetScorePlan.planLevels(List.of(), 3, 1L)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TargetScorePlan.planLevels(KEYS, 0, 1L)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TargetScorePlan.planLevels(List.of("a", "a"), 2, 1L))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void withTheDefaultAnchorsTheLevelIsTheNearestAnchorAndATieGoesToTheLowerOne() {
    var anchors = TargetScorePlan.DEFAULT_ANCHORS;

    assertThat(anchors).containsExactly(25, 60, 90);
    assertThat(TargetScorePlan.levelOfScore(0, anchors)).isEqualTo("LOW");
    assertThat(TargetScorePlan.levelOfScore(40, anchors)).isEqualTo("LOW");
    assertThat(TargetScorePlan.levelOfScore(42, anchors)).isEqualTo("LOW");
    assertThat(TargetScorePlan.levelOfScore(43, anchors)).isEqualTo("MEDIUM");
    assertThat(TargetScorePlan.levelOfScore(70, anchors)).isEqualTo("MEDIUM");
    assertThat(TargetScorePlan.levelOfScore(75, anchors)).isEqualTo("MEDIUM");
    assertThat(TargetScorePlan.levelOfScore(76, anchors)).isEqualTo("HIGH");
    assertThat(TargetScorePlan.levelOfScore(100, anchors)).isEqualTo("HIGH");
    assertThat(TargetScorePlan.anchorScoreOf(15, anchors)).isEqualTo(25);
    assertThat(TargetScorePlan.anchorScoreOf(65, anchors)).isEqualTo(60);
    assertThat(TargetScorePlan.anchorScoreOf(95, anchors)).isEqualTo(90);
  }

  @Test
  void withTheTeachersAnchorsTheCutsMoveWithThem() {
    var anchors = List.of(20, 60, 90);

    assertThat(TargetScorePlan.levelOfScore(40, anchors)).isEqualTo("LOW");
    assertThat(TargetScorePlan.levelOfScore(41, anchors)).isEqualTo("MEDIUM");
    assertThat(TargetScorePlan.levelOfScore(72, anchors)).isEqualTo("MEDIUM");
    assertThat(TargetScorePlan.levelOfScore(76, anchors)).isEqualTo("HIGH");
    assertThat(TargetScorePlan.anchorScoreOf(40, anchors)).isEqualTo(20);
    assertThat(TargetScorePlan.anchorScoreOf(72, anchors)).isEqualTo(60);
    // Anclas bajas: el 25 por defecto ya no es el nivel bajo.
    assertThat(TargetScorePlan.levelOfScore(25, List.of(5, 30, 90))).isEqualTo("MEDIUM");
  }

  @Test
  void anchorsThatAreNotThreeAreRejected() {
    assertThatThrownBy(() -> TargetScorePlan.levelOfScore(50, List.of(25, 60)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TargetScorePlan.anchorScoreOf(50, List.of()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TargetScorePlan.planLevels(KEYS, 3, 1L, Map.of("claridad", List.of(1, 2))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theLevelPlanTargetsTheTeachersAnchorScoresAndDefaultsTheDimensionsWithoutAnchors() {
    var plan = TargetScorePlan.planLevels(KEYS, 6, 5L, Map.of("autonomia", List.of(20, 60, 90),
        "claridad", List.of(10, 50, 95)));

    assertThat(plan).hasSize(6);
    assertThat(plan.stream().map(vector -> vector.get("autonomia"))).containsExactlyInAnyOrder(20, 20, 60, 60, 90, 90);
    assertThat(plan.stream().map(vector -> vector.get("claridad"))).containsExactlyInAnyOrder(10, 10, 50, 50, 95, 95);
    assertThat(plan.stream().map(vector -> vector.get("progresion"))).containsExactlyInAnyOrder(25, 25, 60, 60, 90, 90);
  }

  @Test
  void theLevelPlanWithoutAnchorsIsTheSameAsWithTheDefaultOnes() {
    assertThat(TargetScorePlan.planLevels(KEYS, 6, 5L)).isEqualTo(TargetScorePlan.planLevels(KEYS, 6, 5L, Map.of()));
  }
}
