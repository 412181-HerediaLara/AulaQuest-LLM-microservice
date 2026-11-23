package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort.DeploymentTarget;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationModelDefaultTest {
  private final CalibrationDraftRunPort runs = mock(CalibrationDraftRunPort.class);
  private final UUID course = UUID.randomUUID();
  private final DeploymentTarget own = new DeploymentTarget(UUID.randomUUID());
  private final DeploymentTarget inUse = new DeploymentTarget(UUID.randomUUID());
  private final DeploymentTarget candidate = new DeploymentTarget(UUID.randomUUID());

  @Test
  void aCourseCalibratesWithItsOwnEvaluatorFirst() {
    when(runs.courseEvaluator(course)).thenReturn(Optional.of(own));

    assertThat(CalibrationModelDefault.of(runs, course)).contains(own);
    verify(runs, never()).activeEvaluator(any());
  }

  @Test
  void theSelectedCandidateTakesPrecedenceOverACourseEvaluator() {
    when(runs.calibrationTarget()).thenReturn(Optional.of(candidate));
    when(runs.courseEvaluator(course)).thenReturn(Optional.of(own));

    assertThat(CalibrationModelDefault.of(runs, course)).contains(candidate);
  }

  @Test
  void aCourseUsesTheCandidateRatherThanTheEvaluatorInUse() {
    when(runs.activeEvaluator(course)).thenReturn(Optional.of(inUse));
    when(runs.calibrationTarget()).thenReturn(Optional.of(candidate));

    assertThat(CalibrationModelDefault.of(runs, course)).contains(candidate);
  }

  @Test
  void withoutAnEvaluatorInUseACourseFallsBackToTheCandidate() {
    when(runs.calibrationTarget()).thenReturn(Optional.of(candidate));

    assertThat(CalibrationModelDefault.of(runs, course)).contains(candidate);
  }

  @Test
  void thePlatformCalibratesTheCandidateAndOtherwiseTheEvaluatorInUse() {
    when(runs.calibrationTarget()).thenReturn(Optional.of(candidate));
    when(runs.activeEvaluator(null)).thenReturn(Optional.of(inUse));
    assertThat(CalibrationModelDefault.of(runs, null)).contains(candidate);

    when(runs.calibrationTarget()).thenReturn(Optional.empty());
    assertThat(CalibrationModelDefault.of(runs, null)).contains(inUse);
    verify(runs, never()).courseEvaluator(any());
  }

  @Test
  void withNoModelAtAllThereIsNoDefault() {
    assertThat(CalibrationModelDefault.of(runs, course)).isEmpty();
    assertThat(CalibrationModelDefault.of(runs, null)).isEmpty();
  }
}
