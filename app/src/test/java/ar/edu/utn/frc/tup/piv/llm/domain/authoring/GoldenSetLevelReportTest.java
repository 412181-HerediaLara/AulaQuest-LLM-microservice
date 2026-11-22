package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Estado de la cobertura de niveles que se muestra en el detalle del golden set (decisión 13). */
class GoldenSetLevelReportTest {
  private static final List<Integer> SCALE = List.of(25, 60, 90);
  private static final Map<String, List<Integer>> ANCHORS = Map.of("a", SCALE);

  /** @param level nivel del caso: 0 bajo, 1 medio, 2 alto
   * @return la nota del criterio "a" en ese nivel */
  private static Map<String, Integer> score(int level) {
    return Map.of("a", SCALE.get(level));
  }

  @Test
  void aSetWithoutRubricIsUnknownAndHasNoCriteria() {
    var report = GoldenSetLevelCoverage.report(6, List.of(score(0)), null);

    assertThat(report.status()).isEqualTo(GoldenSetLevelCoverage.Status.UNKNOWN);
    assertThat(report.criteria()).isEmpty();
  }

  @Test
  void aSetWithTwoCasesPerLevelIsComplete() {
    var scores = List.of(score(0), score(0), score(1), score(1), score(2), score(2));

    var report = GoldenSetLevelCoverage.report(6, scores, ANCHORS);

    assertThat(report.status()).isEqualTo(GoldenSetLevelCoverage.Status.COMPLETE);
    assertThat(report.criteria()).isEmpty();
  }

  @Test
  void aSetWithFewerThanThreeCasesAndGapsIsMissing() {
    var report = GoldenSetLevelCoverage.report(2, List.of(score(0), score(0)), ANCHORS);

    assertThat(report.status()).isEqualTo(GoldenSetLevelCoverage.Status.MISSING);
    assertThat(report.criteria()).hasSize(1);
    assertThat(report.criteria().get(0).criterion()).isEqualTo("a");
    assertThat(report.criteria().get(0).missing())
        .containsEntry("LOW", 0).containsEntry("MEDIUM", 2).containsEntry("HIGH", 2);
  }

  @Test
  void aSetWithThreeOrMoreCasesAndGapsIsIncomplete() {
    var report = GoldenSetLevelCoverage.report(4, List.of(score(0), score(0), score(1), score(2)), ANCHORS);

    assertThat(report.status()).isEqualTo(GoldenSetLevelCoverage.Status.INCOMPLETE);
    assertThat(report.criteria().get(0).missing()).containsEntry("MEDIUM", 1).containsEntry("HIGH", 1);
  }
}
