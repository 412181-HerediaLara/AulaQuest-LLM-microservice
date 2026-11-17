package ar.edu.utn.frc.tup.piv.llm.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HarnessStatisticsTest {

  @Test
  void zeroFailuresIn100RunsMeetsThreePercentTarget() {
    double upper = HarnessStatistics.upperBound95(0, 100);

    assertTrue(upper <= HarnessStatistics.TARGET_RATE, "cota " + upper);
    assertEquals(0.0295, upper, 5e-5);
    assertEquals(1 - Math.pow(0.05, 1.0 / 100), upper, 1e-6);
  }

  @Test
  void minimumRunsWithoutFailureIsTheSmallestCountUnderTheTarget() {
    int minimum = HarnessStatistics.minimumRunsWithoutFailure();

    assertEquals(99, minimum);
    assertTrue(HarnessStatistics.upperBound95(0, minimum) < HarnessStatistics.TARGET_RATE);
    assertTrue(HarnessStatistics.upperBound95(0, minimum - 1) >= HarnessStatistics.TARGET_RATE);
  }

  @Test
  void oneFailureIn160RunsMeetsThreePercentTarget() {
    double upper = HarnessStatistics.upperBound95(1, 160);

    assertTrue(upper <= HarnessStatistics.TARGET_RATE, "cota " + upper);
  }

  @Test
  void oneFailureIn100RunsExceedsThreePercentTarget() {
    assertTrue(HarnessStatistics.upperBound95(1, 100) > HarnessStatistics.TARGET_RATE);
  }

  @Test
  void allFailuresGiveUpperBoundOfOne() {
    assertEquals(1.0, HarnessStatistics.upperBound95(5, 5));
  }

  @Test
  void rejectsInvalidCounts() {
    assertThrows(IllegalArgumentException.class, () -> HarnessStatistics.upperBound95(0, 0));
    assertThrows(IllegalArgumentException.class, () -> HarnessStatistics.upperBound95(3, 2));
    assertThrows(IllegalArgumentException.class, () -> HarnessStatistics.upperBound95(-1, 2));
  }
}
