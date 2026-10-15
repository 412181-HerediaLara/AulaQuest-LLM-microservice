package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HierarchicalCalibrationServicesTest {
  @Test
  void createsDraftFromCourseBaselineWithoutCatalogLookup() {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    UUID course = UUID.randomUUID(), challenge = UUID.randomUUID(), run = UUID.randomUUID();
    var baseline = new CourseBaseline(UUID.randomUUID(), course, run, UUID.randomUUID(), UUID.randomUUID(), "hash");
    when(hierarchy.findBaseline(course, run)).thenReturn(Optional.of(baseline));
    new ChallengeCalibrationService(hierarchy, mock(SkillVersionPort.class)).create(course, challenge,
        run,
        new CallerIdentity("llm-service", UUID.randomUUID(), "req", null));
    verify(hierarchy).saveOverlay(any(), any());
  }
}
