package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluationStatusPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourseEvaluationStatusServiceTest {

  private final UUID courseId = UUID.randomUUID();
  private final UUID runId = UUID.randomUUID();
  private final ActiveCalibration active = new ActiveCalibration(courseId, runId, OffsetDateTime.now());

  @Test
  void theActiveCalibrationIsOutdatedWhenTheCoursesSkillsNoLongerMatchItsSnapshot() {
    var versions = mock(CalibrationSkillsVersions.class);
    when(versions.isGoverningOutdated(runId, courseId)).thenReturn(true);
    var service = new CourseEvaluationStatusService(mock(CourseEvaluationStatusPort.class));
    service.setSkillsVersions(versions);

    assertThat(service.skillsOutdated(active)).isTrue();
  }

  @Test
  void theActiveCalibrationIsCurrentWhenTheSkillsStillMatch() {
    var versions = mock(CalibrationSkillsVersions.class);
    when(versions.isGoverningOutdated(runId, courseId)).thenReturn(false);
    var service = new CourseEvaluationStatusService(mock(CourseEvaluationStatusPort.class));
    service.setSkillsVersions(versions);

    assertThat(service.skillsOutdated(active)).isFalse();
  }

  @Test
  void withoutTheSkillsDetectorTheCalibrationIsNeverMarkedOutdated() {
    var service = new CourseEvaluationStatusService(mock(CourseEvaluationStatusPort.class));

    assertThat(service.skillsOutdated(active)).isFalse();
  }
}
