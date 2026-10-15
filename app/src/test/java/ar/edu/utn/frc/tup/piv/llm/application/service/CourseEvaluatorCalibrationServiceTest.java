package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Assignment;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourseEvaluatorCalibrationServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID RUN = UUID.randomUUID();
  private static final UUID MODEL = UUID.randomUUID();

  private final CourseModelAssignmentPort assignments = mock(CourseModelAssignmentPort.class);
  private final CalibrationRunDeploymentPort runs = mock(CalibrationRunDeploymentPort.class);
  private final CourseEvaluatorCalibrationService service =
      new CourseEvaluatorCalibrationService(assignments, runs);

  @Test
  void courseEvaluator_isThePrincipalTheCourseChose() {
    when(assignments.find(COURSE, "evaluator"))
        .thenReturn(Optional.of(new Assignment(MODEL, List.of(), "PENDING_CALIBRATION")));

    assertThat(service.courseEvaluator(COURSE)).contains(MODEL);
  }

  @Test
  void courseEvaluator_isEmptyWhenTheCourseUsesTheGlobalOne() {
    when(assignments.find(COURSE, "evaluator")).thenReturn(Optional.empty());

    assertThat(service.courseEvaluator(COURSE)).isEmpty();
  }

  @Test
  void activateCourseEvaluator_activatesThePendingAssignmentOfTheCalibratedModel() {
    when(runs.deployment(COURSE, RUN)).thenReturn(Optional.of(MODEL));
    when(runs.hasPassedBaseCalibration(MODEL)).thenReturn(true);
    when(assignments.activatePending(COURSE, "evaluator", MODEL)).thenReturn(true);

    assertThat(service.activateCourseEvaluator(COURSE, RUN)).isTrue();
  }

  @Test
  void activateCourseEvaluator_keepsItPendingWithoutTheBaseCalibration() {
    when(runs.deployment(COURSE, RUN)).thenReturn(Optional.of(MODEL));
    when(runs.hasPassedBaseCalibration(MODEL)).thenReturn(false);

    assertThat(service.activateCourseEvaluator(COURSE, RUN)).isFalse();
    verify(assignments, never()).activatePending(any(), any(), any());
  }

  @Test
  void activateCourseEvaluator_doesNothingWhenTheRunIsNotOfTheCourse() {
    when(runs.deployment(COURSE, RUN)).thenReturn(Optional.empty());

    assertThat(service.activateCourseEvaluator(COURSE, RUN)).isFalse();
    verify(assignments, never()).activatePending(any(), any(), any());
  }
}
