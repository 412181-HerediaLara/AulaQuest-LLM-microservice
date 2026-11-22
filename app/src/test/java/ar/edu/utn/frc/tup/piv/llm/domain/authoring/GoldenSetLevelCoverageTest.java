package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Decisión 13: desde seis casos, cada criterio necesita dos casos por nivel
 * medidos con sus propias anclas; con tres a cinco casos solo hay aviso. */
class GoldenSetLevelCoverageTest {
  private static final Map<String, List<Integer>> ANCHORS =
      Map.of("a", List.of(25, 60, 90), "b", List.of(20, 55, 90));

  /** Seis casos con dos de cada nivel en los dos criterios, en orden de nivel. */
  private static List<Map<String, Integer>> fullSix() {
    var cases = new ArrayList<Map<String, Integer>>();
    for (int level : new int[] {0, 0, 1, 1, 2, 2}) {
      cases.add(Map.of("a", ANCHORS.get("a").get(level), "b", ANCHORS.get("b").get(level)));
    }
    return cases;
  }

  @Test
  void theThresholdsAreFiveFreeAndSixEnforcedAndThreeWarned() {
    assertThat(GoldenSetLevelCoverage.enforced(5)).isFalse();
    assertThat(GoldenSetLevelCoverage.enforced(6)).isTrue();
    assertThat(GoldenSetLevelCoverage.enforced(12)).isTrue();
    assertThat(GoldenSetLevelCoverage.warned(2)).isFalse();
    assertThat(GoldenSetLevelCoverage.warned(3)).isTrue();
    assertThat(GoldenSetLevelCoverage.warned(5)).isTrue();
    assertThat(GoldenSetLevelCoverage.warned(6)).isFalse();
  }

  @Test
  void coverageCountsEachCriterionIndependently() {
    var anchors = Map.of("a", List.of(25, 60, 90), "b", List.of(25, 60, 90));
    var scores = List.of(Map.of("a", 25, "b", 60), Map.of("a", 25, "b", 60),
        Map.of("a", 60, "b", 60), Map.of("a", 60, "b", 60),
        Map.of("a", 90, "b", 90), Map.of("a", 90, "b", 90));
    assertThat(GoldenSetLevelCoverage.missingByCriterion(scores, anchors))
        .containsExactly(new GoldenSetLevelCoverage.CriterionMissing("b", Map.of("LOW", 2, "MEDIUM", 0, "HIGH", 0)));
  }

  @Test
  void aCriterionLevelIsReadWithItsOwnAnchors() {
    // 40 queda cerca de 25 en "a" (bajo) y cerca de 55 en "b" (medio).
    var scores = List.of(Map.of("a", 40, "b", 40), Map.of("a", 40, "b", 40));
    assertThat(GoldenSetLevelCoverage.missingByCriterion(scores, ANCHORS))
        .containsExactlyInAnyOrder(
            new GoldenSetLevelCoverage.CriterionMissing("a", Map.of("LOW", 0, "MEDIUM", 2, "HIGH", 2)),
            new GoldenSetLevelCoverage.CriterionMissing("b", Map.of("LOW", 2, "MEDIUM", 0, "HIGH", 2)));
  }

  @Test
  void sixCasesWithTwoPerLevelPerCriterionAreComplete() {
    assertThat(GoldenSetLevelCoverage.issues(6, fullSix(), ANCHORS)).isEmpty();
    assertThat(GoldenSetLevelCoverage.missingByCriterion(fullSix(), ANCHORS)).isEmpty();
  }

  @Test
  void sixCasesWithAMissingLevelAreAnErrorPerCriterion() {
    var cases = new ArrayList<>(fullSix());
    cases.set(4, Map.of("a", 25, "b", 20));
    cases.set(5, Map.of("a", 25, "b", 20));
    var issues = GoldenSetLevelCoverage.issues(6, cases, ANCHORS);
    assertThat(issues).hasSize(2).allSatisfy(issue -> {
      assertThat(issue.code()).isEqualTo(GoldenSetLevelCoverage.CODE);
      assertThat(issue.path()).isEqualTo("/golden_cases");
      assertThat(GoldenSetLevelCoverage.isWarning(issue)).isFalse();
      assertThat(issue.params()).containsEntry("missing", Map.of("LOW", 0, "MEDIUM", 0, "HIGH", 2));
    });
    assertThat(issues).extracting(issue -> issue.params().get("criterion")).containsExactlyInAnyOrder("a", "b");
  }

  @Test
  void threeToFiveCasesOnlyWarnWithLevelsIncomplete() {
    var three = fullSix().subList(0, 3);
    var issues = GoldenSetLevelCoverage.issues(3, three, ANCHORS);
    assertThat(issues).isNotEmpty().allSatisfy(issue -> {
      assertThat(issue.code()).isEqualTo(GoldenSetLevelCoverage.INCOMPLETE);
      assertThat(GoldenSetLevelCoverage.isWarning(issue)).isTrue();
    });
    assertThat(GoldenSetLevelCoverage.issues(5, fullSix().subList(0, 5), ANCHORS)).allSatisfy(issue ->
        assertThat(GoldenSetLevelCoverage.isWarning(issue)).isTrue());
  }

  @Test
  void aSetWithOneOrTwoCasesIsNotReportedYet() {
    assertThat(GoldenSetLevelCoverage.issues(2, fullSix().subList(0, 2), ANCHORS)).isEmpty();
  }

  @Test
  void aCriterionWithoutThreeAnchorsIsNotMeasured() {
    var anchors = Map.of("a", List.of(25, 90));
    assertThat(GoldenSetLevelCoverage.missingByCriterion(fullSix(), anchors)).isEmpty();
  }
}
