package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationHierarchyDomainTest {
  @Test void acceptsZeroWeightButRejectsNegative() {
    var id = UUID.randomUUID();
    assertEquals(BigDecimal.ZERO, new Subcriterion(id, "quality", "clarity", BigDecimal.ZERO, "CHALLENGE").weight());
    assertThrows(IllegalArgumentException.class, () -> new Subcriterion(id, "quality", "clarity", BigDecimal.valueOf(-1), "CHALLENGE"));
  }

  @Test void rejectsInvalidRevision() {
    var course = UUID.randomUUID();
    assertThrows(IllegalArgumentException.class, () -> new ChallengeOverlay(UUID.randomUUID(), course, UUID.randomUUID(), UUID.randomUUID(), "DRAFT", 0, "INHERITED"));
  }

  @Test void validatesCalibrationMetric() {
    UUID id = UUID.randomUUID();
    var metric = new CalibrationMetric(id, id, id, BigDecimal.TEN, BigDecimal.ONE,
        BigDecimal.ONE, BigDecimal.ZERO);
    assertEquals(BigDecimal.ONE, metric.modelScore());
    assertThrows(IllegalArgumentException.class, () -> new CalibrationMetric(id, id, id,
        BigDecimal.valueOf(101), BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO));
    assertThrows(IllegalArgumentException.class, () -> new CalibrationMetric(id, id, id,
        BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE.negate(), BigDecimal.ZERO));
  }
}
