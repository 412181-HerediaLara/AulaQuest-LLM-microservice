package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationStateMachine.CalibrationState;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationWorkflowServiceCoverageTest {

  @Test
  void startsAndFinishesRunsThroughValidTransitions() {
    var store = mock(CalibrationWorkflowService.CalibrationWorkflowStore.class);
    var service = new CalibrationWorkflowService(store);
    UUID runId = UUID.randomUUID();
    when(store.transition(runId, CalibrationState.QUEUED, CalibrationState.RUNNING))
        .thenReturn(true);
    when(store.transition(runId, CalibrationState.RUNNING, CalibrationState.PASSED))
        .thenReturn(true);
    when(store.transition(runId, CalibrationState.RUNNING, CalibrationState.FAILED))
        .thenReturn(true);

    service.start(runId);
    service.finish(runId, true);
    service.finish(runId, false);

    verify(store).transition(runId, CalibrationState.QUEUED, CalibrationState.RUNNING);
    verify(store, times(1)).transition(runId, CalibrationState.RUNNING, CalibrationState.PASSED);
    verify(store, times(1)).transition(runId, CalibrationState.RUNNING, CalibrationState.FAILED);
  }

  @Test
  void rejectsTransitionsRejectedByTheStore() {
    var store = mock(CalibrationWorkflowService.CalibrationWorkflowStore.class);
    var service = new CalibrationWorkflowService(store);
    when(store.transition(any(), any(), any())).thenReturn(false);
    assertThatThrownBy(() -> service.start(UUID.randomUUID()))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> service.finish(UUID.randomUUID(), true))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void activatesAPassedCalibrationWithinTheCourse() {
    var store = mock(CalibrationWorkflowService.CalibrationWorkflowStore.class);
    var service = new CalibrationWorkflowService(store);
    UUID course = UUID.randomUUID(), run = UUID.randomUUID();
    when(store.isPassed(course, run)).thenReturn(true);
    CallerIdentity actor = new CallerIdentity("llm-service", UUID.randomUUID(), "r", "t");
    service.activate(course, run, actor);
    verify(store).activate(course, run, actor);
  }

  @Test
  void rejectsActivationOfAnUnpassedCalibration() {
    var store = mock(CalibrationWorkflowService.CalibrationWorkflowStore.class);
    var service = new CalibrationWorkflowService(store);
    when(store.isPassed(any(), any())).thenReturn(false);
    assertThatThrownBy(
            () ->
                service.activate(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    new CallerIdentity("llm-service", UUID.randomUUID(), null, null)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void activatingACourseCalibrationActivatesTheCourseEvaluator() {
    var store = mock(CalibrationWorkflowService.CalibrationWorkflowStore.class);
    var evaluators = mock(CourseEvaluatorCalibrationService.class);
    var service = new CalibrationWorkflowService(store, evaluators);
    UUID course = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("workbench", UUID.randomUUID(), null, null);
    when(store.isPassed(course, run)).thenReturn(true);

    service.activate(course, run, actor);

    verify(store).activate(course, run, actor);
    verify(evaluators).activateCourseEvaluator(course, run);
    // Al activarse, el equipo que certificó la corrida queda fijado en el curso.
    verify(evaluators).pinCertifiedTeam(course, run, actor.delegatedUserId());
  }

  @Test
  void aCalibrationThatDidNotPassLeavesTheCourseEvaluatorPending() {
    var store = mock(CalibrationWorkflowService.CalibrationWorkflowStore.class);
    var evaluators = mock(CourseEvaluatorCalibrationService.class);
    var service = new CalibrationWorkflowService(store, evaluators);
    UUID course = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("workbench", UUID.randomUUID(), null, null);
    when(store.isPassed(course, run)).thenReturn(false);

    assertThatThrownBy(() -> service.activate(course, run, actor))
        .isInstanceOf(IllegalStateException.class);
    verify(evaluators, never()).activateCourseEvaluator(any(), any());
  }
}
