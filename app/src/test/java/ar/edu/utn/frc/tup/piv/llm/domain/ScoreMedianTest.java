package ar.edu.utn.frc.tup.piv.llm.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ScoreMedianTest {

  @Test
  void oddCountTakesTheCentralValue() {
    var medians = ScoreMedian.of(List.of(
        Map.of(Dimension.AUTONOMY, 60), Map.of(Dimension.AUTONOMY, 80), Map.of(Dimension.AUTONOMY, 70)));

    assertThat(medians).containsEntry(Dimension.AUTONOMY, 70);
  }

  @Test
  void evenCountAveragesTheTwoCentralValuesRoundedHalfUp() {
    var medians = ScoreMedian.of(List.of(
        Map.of(Dimension.CLARITY, 70), Map.of(Dimension.CLARITY, 75)));

    assertThat(medians).containsEntry(Dimension.CLARITY, 73);
  }

  @Test
  void evenCountRoundsHalfUpNotDown() {
    var medians = ScoreMedian.of(List.of(
        Map.of("x", 60), Map.of("x", 61)));

    assertThat(medians).containsEntry("x", 61);
  }

  @Test
  void evenCountOfFourUsesTheTwoCentralValuesNotTheExtremes() {
    var medians = ScoreMedian.of(List.of(
        Map.of("x", 10), Map.of("x", 90), Map.of("x", 50), Map.of("x", 40)));

    // Ordenados: 10, 40, 50, 90. Centrales 40 y 50 → 45.
    assertThat(medians).containsEntry("x", 45);
  }

  @Test
  void aSingleRepetitionIsItsOwnMedian() {
    var medians = ScoreMedian.of(List.of(Map.of(Dimension.PROGRESSION, 42)));

    assertThat(medians).containsExactly(Map.entry(Dimension.PROGRESSION, 42));
  }

  @Test
  void medianIsComputedPerKeyIndependently() {
    var medians = ScoreMedian.of(List.of(
        Map.of("a", 10, "b", 90),
        Map.of("a", 30, "b", 70),
        Map.of("a", 20, "b", 80)));

    assertThat(medians).containsEntry("a", 20).containsEntry("b", 80);
  }

  @Test
  void onlyKeysPresentInEveryRepetitionAreKept() {
    var medians = ScoreMedian.of(List.of(
        Map.of("a", 10, "b", 50, "c", 90),
        Map.of("a", 30, "b", 60),
        Map.of("a", 20, "b", 70, "d", 5)));

    assertThat(medians).containsOnlyKeys("a", "b");
    assertThat(medians).containsEntry("a", 20).containsEntry("b", 60);
  }

  @Test
  void emptyListIsRejected() {
    assertThatThrownBy(() -> ScoreMedian.of(List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
