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

  @Test void rejectsInvalidRevisionAndMissingProfileHash() {
    var course = UUID.randomUUID();
    assertThrows(IllegalArgumentException.class, () -> new ChallengeOverlay(UUID.randomUUID(), course, UUID.randomUUID(), UUID.randomUUID(), "DRAFT", 0, "INHERITED"));
    var baseline = new CourseBaseline(UUID.randomUUID(), course, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "hash");
    assertThrows(IllegalArgumentException.class, () -> new EffectiveEvaluationProfile(baseline, null, java.util.List.of(), " "));
  }

  @Test void validatesAllCalibrationRecords() {
    UUID id = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    var baseline = new CourseBaseline(id, course, id, id, id, "hash");
    var overlay = new ChallengeOverlay(id, course, id, id, "DRAFT", 1, "INHERITED");
    var profile = new EffectiveEvaluationProfile(baseline, overlay, java.util.List.of(), "hash");
    var conflict = new RebaseConflict(id, overlay.id(), "key", "CONFLICTED", null);
    var metric = new CalibrationMetric(id, id, id, BigDecimal.TEN, BigDecimal.ONE,
        BigDecimal.ONE, BigDecimal.ZERO);
    assertEquals(baseline, profile.baseline());
    assertEquals("CONFLICTED", conflict.classification());
    assertEquals(BigDecimal.ONE, metric.modelScore());
    assertThrows(NullPointerException.class, () -> new RebaseConflict(null, id, "key", "A", null));
    assertThrows(IllegalArgumentException.class, () -> new CalibrationMetric(id, id, id,
        BigDecimal.valueOf(101), BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO));
    assertThrows(IllegalArgumentException.class, () -> new CalibrationMetric(id, id, id,
        BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE.negate(), BigDecimal.ZERO));
  }
}
