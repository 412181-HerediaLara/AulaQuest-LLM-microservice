package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class UnstableCaseTest {
  @Test
  void spreadAboveTheThresholdInAnyDimensionIsUnstable() {
    assertTrue(CaseStability.isUnstable(List.of(Map.of("A", 10, "B", 50), Map.of("A", 30, "B", 52)), 15));
  }

  @Test
  void spreadEqualToTheThresholdIsStable() {
    assertFalse(CaseStability.isUnstable(List.of(Map.of("A", 10, "B", 50), Map.of("A", 25, "B", 52)), 15));
  }

  @Test
  void theThresholdIsConfigurable() {
    var repetitions = List.of(Map.of("A", 40), Map.of("A", 60), Map.of("A", 80));
    assertTrue(CaseStability.isUnstable(repetitions, 15));
    assertFalse(CaseStability.isUnstable(repetitions, 40));
  }

  @Test
  void withoutEnoughRepetitionsTheCaseIsStable() {
    assertFalse(CaseStability.isUnstable(null, 15));
    assertFalse(CaseStability.isUnstable(List.of(), 15));
    assertFalse(CaseStability.isUnstable(List.of(Map.of("A", 10)), 15));
  }
}
