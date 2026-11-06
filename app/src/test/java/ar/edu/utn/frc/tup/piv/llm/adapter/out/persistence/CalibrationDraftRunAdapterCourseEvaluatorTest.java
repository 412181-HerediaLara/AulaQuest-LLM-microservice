package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort.DeploymentTarget;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluatorCalibrationService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationDraftRunAdapterCourseEvaluatorTest {
  private final CourseEvaluatorCalibrationService evaluators = mock(CourseEvaluatorCalibrationService.class);
  private final CalibrationRunRepository runs = mock(CalibrationRunRepository.class);
  private final CalibrationDraftRunAdapter adapter = new CalibrationDraftRunAdapter(
      runs, mock(CourseGoldenSetRepository.class),
      mock(ProviderCredentialRepository.class), mock(CalibrationReproducibilityRepository.class),
      mock(AuditRepository.class), evaluators);

  @Test
  void courseEvaluator_isTheModelTheCourseChose() {
    UUID course = UUID.randomUUID();
    UUID model = UUID.randomUUID();
    when(evaluators.courseEvaluator(course)).thenReturn(Optional.of(model));

    assertThat(adapter.courseEvaluator(course)).contains(new DeploymentTarget(model));
  }

  @Test
  void courseEvaluator_isEmptyWhenTheCourseUsesTheGlobalOne() {
    UUID course = UUID.randomUUID();
    when(evaluators.courseEvaluator(course)).thenReturn(Optional.empty());

    assertThat(adapter.courseEvaluator(course)).isEmpty();
  }

  @Test
  void runIds_areTheDraftGroupRuns() {
    UUID course = UUID.randomUUID();
    UUID draft = UUID.randomUUID();
    List<UUID> group = List.of(UUID.randomUUID(), UUID.randomUUID());
    when(runs.draftRunIds(course, draft)).thenReturn(group);

    assertThat(adapter.runIds(course, draft)).isEqualTo(group);
    verify(runs).draftRunIds(course, draft);
  }
}
