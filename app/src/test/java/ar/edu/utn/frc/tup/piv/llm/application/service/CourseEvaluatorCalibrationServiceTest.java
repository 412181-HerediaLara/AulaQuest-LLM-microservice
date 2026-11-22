package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.CertifiedDeployments;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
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

  // Al activar una calibración, A, B y el árbitro certificados quedan fijados en el curso.
  private static final UUID MODEL_B = UUID.randomUUID();
  private static final UUID ARBITER = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private final CalibratedRubricPort calibrated = mock(CalibratedRubricPort.class);
  private final CourseEvaluatorCalibrationService pinning =
      new CourseEvaluatorCalibrationService(assignments, runs, calibrated);

  private void certified(CertifiedDeployments team) {
    when(runs.deployment(COURSE, RUN)).thenReturn(Optional.of(MODEL));
    when(calibrated.certifiedDeploymentsOf(RUN)).thenReturn(team);
  }

  @Test
  void pinCertifiedTeam_fixesAAndBAndTheArbiterInTheCourseAsActive() {
    certified(new CertifiedDeployments(MODEL, MODEL_B, ARBITER));

    pinning.pinCertifiedTeam(COURSE, RUN, ACTOR);

    verify(assignments).replace(COURSE, "evaluator", new Assignment(MODEL, List.of(), "ACTIVE"), ACTOR);
    verify(assignments).replace(COURSE, "evaluator_b", new Assignment(MODEL_B, List.of(), "ACTIVE"), ACTOR);
    verify(assignments).replace(COURSE, "evaluator_arbiter", new Assignment(ARBITER, List.of(), "ACTIVE"), ACTOR);
  }

  @Test
  void pinCertifiedTeam_withoutACertifiedTeamFixesOnlyA() {
    certified(new CertifiedDeployments(MODEL, MODEL_B, null));

    pinning.pinCertifiedTeam(COURSE, RUN, ACTOR);

    verify(assignments).replace(COURSE, "evaluator", new Assignment(MODEL, List.of(), "ACTIVE"), ACTOR);
    verify(assignments, never()).replace(any(), org.mockito.ArgumentMatchers.eq("evaluator_b"), any(), any());
    verify(assignments, never()).replace(any(), org.mockito.ArgumentMatchers.eq("evaluator_arbiter"), any(), any());
  }

  @Test
  void pinCertifiedTeam_leavesWhatIsAlreadyPinnedAndTheModelTheTeacherChoseToCalibrateNext() {
    certified(new CertifiedDeployments(MODEL, MODEL_B, ARBITER));
    when(assignments.find(COURSE, "evaluator"))
        .thenReturn(Optional.of(new Assignment(UUID.randomUUID(), List.of(), "PENDING_CALIBRATION")));
    when(assignments.find(COURSE, "evaluator_b"))
        .thenReturn(Optional.of(new Assignment(MODEL_B, List.of(), "ACTIVE")));

    pinning.pinCertifiedTeam(COURSE, RUN, ACTOR);

    verify(assignments, never()).replace(any(), org.mockito.ArgumentMatchers.eq("evaluator"), any(), any());
    verify(assignments, never()).replace(any(), org.mockito.ArgumentMatchers.eq("evaluator_b"), any(), any());
    verify(assignments).replace(COURSE, "evaluator_arbiter", new Assignment(ARBITER, List.of(), "ACTIVE"), ACTOR);
  }

  @Test
  void pinCertifiedTeam_keepsPendingTheAssignmentOfTheSameModelThatHasNotPassedTheBaseCalibration() {
    certified(new CertifiedDeployments(MODEL, MODEL_B, ARBITER));
    when(assignments.find(COURSE, "evaluator"))
        .thenReturn(Optional.of(new Assignment(MODEL, List.of(), "PENDING_CALIBRATION")));
    when(assignments.find(COURSE, "evaluator_b"))
        .thenReturn(Optional.of(new Assignment(MODEL_B, List.of(), "PENDING_CALIBRATION")));

    pinning.pinCertifiedTeam(COURSE, RUN, ACTOR);

    verify(assignments, never()).replace(any(), org.mockito.ArgumentMatchers.eq("evaluator"), any(), any());
    verify(assignments, never()).replace(any(), org.mockito.ArgumentMatchers.eq("evaluator_b"), any(), any());
    verify(assignments).replace(COURSE, "evaluator_arbiter", new Assignment(ARBITER, List.of(), "ACTIVE"), ACTOR);
  }

  @Test
  void pinCertifiedTeam_doesNothingForARunThatIsNotOfTheCourseOrWithoutCertifiedModels() {
    when(runs.deployment(COURSE, RUN)).thenReturn(Optional.empty());
    pinning.pinCertifiedTeam(COURSE, RUN, ACTOR);
    certified(CertifiedDeployments.NONE);
    pinning.pinCertifiedTeam(COURSE, RUN, ACTOR);
    new CourseEvaluatorCalibrationService(assignments, runs).pinCertifiedTeam(COURSE, RUN, ACTOR);

    verify(assignments, never()).replace(any(), any(), any(), any());
  }
}
