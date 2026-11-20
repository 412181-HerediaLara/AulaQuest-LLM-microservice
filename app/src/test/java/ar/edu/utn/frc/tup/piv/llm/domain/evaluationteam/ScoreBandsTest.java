package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ScoreBandsTest {
  private static final String CITE = "\"citation\":{\"turn\":0,\"text\":\"hola\"}";

  @Test
  void theEdgeBetweenContiguousAnchorsIsTheirMidpointAndTiesGoToTheLowerLevel() {
    var bands = ScoreBands.of(List.of(20, 60, 90)).orElseThrow();

    assertThat(bands.low()).isEqualTo(new ScoreBands.Band(0, 40));
    assertThat(bands.medium()).isEqualTo(new ScoreBands.Band(41, 75));
    assertThat(bands.high()).isEqualTo(new ScoreBands.Band(76, 100));
    assertThat(bands.bandOf(EvaluationLevel.MEDIUM)).isEqualTo(bands.medium());
    assertThat(ScoreBands.of(List.of(25, 60, 90)).orElseThrow().low()).isEqualTo(new ScoreBands.Band(0, 42));
  }

  @Test
  void withoutThreeIncreasingAnchorsThereAreNoBands() {
    assertThat(ScoreBands.of(null)).isEmpty();
    assertThat(ScoreBands.of(List.of(20, 90))).isEmpty();
    assertThat(ScoreBands.of(List.of(60, 60, 90))).isEmpty();
    assertThat(ScoreBands.of(List.of(20, 60, 101))).isEmpty();
    assertThat(ScoreBands.of(java.util.Arrays.asList(20, null, 90))).isEmpty();
  }

  @Test
  void coerceLeavesAScoreInsideItsLevelAndMovesOneOutsideToTheNearestEdge() {
    var bands = ScoreBands.of(List.of(20, 60, 90)).orElseThrow();

    assertThat(bands.coerce(EvaluationLevel.MEDIUM, 55)).isEqualTo(55);
    assertThat(bands.coerce(EvaluationLevel.MEDIUM, 90)).isEqualTo(75);
    assertThat(bands.coerce(EvaluationLevel.MEDIUM, 10)).isEqualTo(41);
    assertThat(bands.coerce(EvaluationLevel.HIGH, 60)).isEqualTo(76);
    assertThat(bands.coerce(EvaluationLevel.LOW, 100)).isEqualTo(40);
    assertThat(bands.bandOf(EvaluationLevel.LOW).contains(40)).isTrue();
    assertThat(bands.bandOf(EvaluationLevel.LOW).contains(41)).isFalse();
  }

  @Test
  void theSectionListsEachDimensionWithItsRangesAndCenters() {
    Map<String, ScoreBands> bands = new LinkedHashMap<>();
    bands.put("autonomy", ScoreBands.of(List.of(20, 60, 90)).orElseThrow());

    assertThat(ScoreBands.section(bands))
        .contains("RANGOS DE PUNTAJE POR NIVEL")
        .contains("- autonomy: low 0 a 40 (centro típico 20), medium 41 a 75 (centro típico 60),"
            + " high 76 a 100 (centro típico 90)");
    assertThat(ScoreBands.section(Map.of())).isEmpty();
    assertThat(ScoreBands.section(null)).isEmpty();
  }

  @Test
  void theParserCorrectsAScoreOutsideItsLevelButKeepsLevelAndCitation() {
    var bands = Map.of("autonomy", ScoreBands.of(List.of(20, 60, 90)).orElseThrow());
    String json = "{\"schemaVersion\":\"team-1.0\",\"dimensions\":["
        + "{\"unitId\":\"autonomy\",\"level\":\"medium\",\"score\":95," + CITE + "},"
        + "{\"unitId\":\"clarity\",\"level\":\"low\",\"score\":99," + CITE + "}]}";

    var fixed = EvaluationTeamParser.parse(json, List.of("autonomy", "clarity"), 1, bands);
    var raw = EvaluationTeamParser.parse(json, List.of("autonomy", "clarity"), 1);

    assertThat(fixed.verdicts().get("autonomy").score()).isEqualTo(75);
    assertThat(fixed.verdicts().get("autonomy").level()).isEqualTo(EvaluationLevel.MEDIUM);
    assertThat(fixed.verdicts().get("autonomy").citation().text()).isEqualTo("hola");
    // Sin rangos para la dimensión, el puntaje queda como vino.
    assertThat(fixed.verdicts().get("clarity").score()).isEqualTo(99);
    assertThat(raw.verdicts().get("autonomy").score()).isEqualTo(95);
  }

  @Test
  void aScoreInsideTheRangeIsNotTouchedEvenWhenItIsNotTheReference() {
    var bands = Map.of("autonomy", ScoreBands.of(List.of(20, 60, 90)).orElseThrow());
    String json = "{\"schemaVersion\":\"team-1.0\",\"dimensions\":["
        + "{\"unitId\":\"autonomy\",\"level\":\"medium\",\"score\":47," + CITE + "}]}";

    assertThat(EvaluationTeamParser.parse(json, List.of("autonomy"), 1, bands).verdicts().get("autonomy").score())
        .isEqualTo(47);
    assertThat(EvaluationTeamParser.parse(json, List.of("autonomy"), 1, null).verdicts().get("autonomy").score())
        .isEqualTo(47);
  }
}
