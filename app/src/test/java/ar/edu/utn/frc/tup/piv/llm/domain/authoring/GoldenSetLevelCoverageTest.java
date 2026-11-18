package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** D5: con más de cinco casos hace falta uno por nivel de ancla. */
class GoldenSetLevelCoverageTest {
  private static final List<List<Integer>> ANCHORS = List.of(List.of(20, 55, 90), List.of(25, 60, 90));

  private static List<Map<String, Integer>> cases(int... scores) {
    return IntStream.of(scores).mapToObj(score -> Map.of("a", score, "b", score)).toList();
  }

  @Test
  void upToFiveCasesAreNeverChecked() {
    assertThat(GoldenSetLevelCoverage.missing(cases(10, 10, 10, 10, 10), ANCHORS)).isEmpty();
  }

  @Test
  void sixCasesWithAllThreeLevelsPass() {
    assertThat(GoldenSetLevelCoverage.missing(cases(20, 20, 55, 60, 90, 95), ANCHORS)).isEmpty();
  }

  @Test
  void reportsTheMissingLevelsInOrder() {
    assertThat(GoldenSetLevelCoverage.missing(cases(20, 25, 30, 22, 28, 24), ANCHORS)).containsExactly("MEDIUM", "HIGH");
    assertThat(GoldenSetLevelCoverage.missing(cases(55, 60, 58, 90, 88, 91), ANCHORS)).containsExactly("LOW");
  }

  @Test
  void aRubricWithoutThreeAnchorsPerDimensionIsNotChecked() {
    assertThat(GoldenSetLevelCoverage.missing(cases(10, 10, 10, 10, 10, 10), List.of(List.of(20, 90)))).isEmpty();
    assertThat(GoldenSetLevelCoverage.missing(cases(10, 10, 10, 10, 10, 10), List.of())).isEmpty();
  }

  @Test
  void theMessageNamesTheLevelsThatAreMissing() {
    assertThat(GoldenSetLevelCoverage.message(List.of("MEDIUM", "HIGH"))).contains("MEDIUM, HIGH").contains("5");
  }
}
