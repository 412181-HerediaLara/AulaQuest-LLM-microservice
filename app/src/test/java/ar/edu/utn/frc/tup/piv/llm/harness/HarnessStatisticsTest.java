package ar.edu.utn.frc.tup.piv.llm.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HarnessStatisticsTest {

  @Test
  void zeroFailuresIn300RunsStaysBelowOnePercent() {
    double upper = HarnessStatistics.upperBound95(0, 300);

    assertTrue(upper < HarnessStatistics.TARGET_RATE, "cota " + upper);
    assertEquals(1 - Math.pow(0.05, 1.0 / 300), upper, 1e-6);
  }

  @Test
  void minimumRunsWithoutFailureIsTheSmallestCountUnderTheTarget() {
    int minimum = HarnessStatistics.minimumRunsWithoutFailure();

    assertEquals(299, minimum);
    assertTrue(HarnessStatistics.upperBound95(0, minimum) < HarnessStatistics.TARGET_RATE);
    assertTrue(HarnessStatistics.upperBound95(0, minimum - 1) >= HarnessStatistics.TARGET_RATE);
  }

  @Test
  void oneFailureIn475RunsIsAroundOnePercent() {
    double upper = HarnessStatistics.upperBound95(1, 475);

    assertTrue(upper > 0.0095 && upper < 0.0101, "cota " + upper);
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
