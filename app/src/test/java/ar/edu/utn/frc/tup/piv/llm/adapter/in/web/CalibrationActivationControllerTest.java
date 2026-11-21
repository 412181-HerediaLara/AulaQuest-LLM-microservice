package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationPreviewService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMigrationConfirmation;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluationStatusService;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CalibrationMigrationPreview;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

class CalibrationActivationControllerTest {
  @Test
  void previewIssuesAConfirmationForOnlyMigrableChallenges() {
    var previews = mock(CalibrationActivationPreviewService.class);
    var confirmations = new CalibrationMigrationConfirmation();
    var activation = mock(CalibrationActivationService.class);
    var status = mock(CourseEvaluationStatusService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller =
        new CalibrationActivationController(
            previews, confirmations, activation, status, identity, courses);
    UUID courseId = UUID.randomUUID(),
        runId = UUID.randomUUID(),
        migrable = UUID.randomUUID(),
        locked = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    CallerIdentity actor = new CallerIdentity("gateway", UUID.randomUUID(), null, null);
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    when(previews.preview(courseId, runId))
        .thenReturn(new CalibrationMigrationPreview(List.of(migrable), List.of(locked)));

    var result = controller.preview(courseId, runId);

    assertThat(result.migrableChallengeIds()).containsExactly(migrable);
    assertThat(result.lockedChallengeIds()).containsExactly(locked);
    verify(courses).requireCourseMutation(courseId, actor);
    assertThat(confirmations.consume(result.previewToken(), courseId, runId, Set.of(migrable)))
        .containsExactly(migrable);
  }

  @Test
  void previewWarnsThatThePackageHasNoEffectWithoutBlockingTheActivation() {
    var previews = mock(CalibrationActivationPreviewService.class);
    var confirmations = new CalibrationMigrationConfirmation();
    var controller = new CalibrationActivationController(previews, confirmations,
        mock(CalibrationActivationService.class), mock(CourseEvaluationStatusService.class),
        mock(GoldenSetAuthorization.class), mock(CourseAuthorization.class));
    UUID courseId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    when(previews.preview(courseId, runId)).thenReturn(new CalibrationMigrationPreview(List.of(), List.of()));
    assertThat(controller.preview(courseId, runId).effect()).isNull();

    when(previews.effect(runId)).thenReturn(java.util.Optional.of(
        ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.compare(
            new ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Measurement(new java.math.BigDecimal("6.0"), null),
            new ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Measurement(new java.math.BigDecimal("6.0"),
                null))));
    var result = controller.preview(courseId, runId);

    assertThat(result.effect().verdict()).isEqualTo("SIN_EFECTO");
    assertThat(result.previewToken()).isNotBlank();
  }

  @Test
  void activateRequiresCourseMutation() {
    var previews = mock(CalibrationActivationPreviewService.class);
    var confirmations = new CalibrationMigrationConfirmation();
    var activation = mock(CalibrationActivationService.class);
    var status = mock(CourseEvaluationStatusService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller =
        new CalibrationActivationController(
            previews, confirmations, activation, status, identity, courses);
    UUID courseId = UUID.randomUUID(), runId = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("gateway", UUID.randomUUID(), null, null);
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    when(status.activeCalibration(courseId)).thenReturn(java.util.Optional.of(
        new ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration(courseId, runId, java.time.OffsetDateTime.now())));

    controller.activate(courseId, runId, new CalibrationActivationController.ActivationInput("tok", Set.of()), null);

    verify(courses).requireCourseMutation(courseId, actor);
  }

  @Test
  void activateTwiceForTheSameRunKeepsTheSameActiveRunAndDelegatesEachCall() {
    var previews = mock(CalibrationActivationPreviewService.class);
    var confirmations = new CalibrationMigrationConfirmation();
    var activation = mock(CalibrationActivationService.class);
    var status = mock(CourseEvaluationStatusService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller =
        new CalibrationActivationController(
            previews, confirmations, activation, status, identity, courses);
    UUID courseId = UUID.randomUUID(), runId = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("gateway", UUID.randomUUID(), null, null);
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    when(status.activeCalibration(courseId)).thenReturn(java.util.Optional.of(
        new ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration(courseId, runId, java.time.OffsetDateTime.now())));
    var input = new CalibrationActivationController.ActivationInput("tok", Set.of());

    var first = controller.activate(courseId, runId, input, null);
    var second = controller.activate(courseId, runId, input, null);

    assertThat(first.getBody().calibrationRunId()).isEqualTo(runId);
    assertThat(second.getBody().calibrationRunId()).isEqualTo(runId);
    verify(activation, org.mockito.Mockito.times(2)).activateAndMigrate(
        courseId, runId, actor, "tok", Set.of());
  }

  @Test
  void readOnlyProfessorCannotActivate() {
    var previews = mock(CalibrationActivationPreviewService.class);
    var confirmations = new CalibrationMigrationConfirmation();
    var activation = mock(CalibrationActivationService.class);
    var status = mock(CourseEvaluationStatusService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller =
        new CalibrationActivationController(
            previews, confirmations, activation, status, identity, courses);
    UUID courseId = UUID.randomUUID(), runId = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("gateway", UUID.randomUUID(), null, null);
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    org.mockito.Mockito.doThrow(new org.springframework.web.server.ResponseStatusException(
            org.springframework.http.HttpStatus.FORBIDDEN, "El actor no tiene permisos de escritura en este curso"))
        .when(courses).requireCourseMutation(courseId, actor);

    org.assertj.core.api.Assertions.assertThatThrownBy(() ->
        controller.activate(courseId, runId, new CalibrationActivationController.ActivationInput("tok", Set.of()), null))
        .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
        .hasMessageContaining("El actor no tiene permisos de escritura en este curso");
  }

  @Test
  void previewRejectsReadOnlyTeacherBeforeIssuingAConfirmation() {
    var previews = mock(CalibrationActivationPreviewService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var controller =
        new CalibrationActivationController(
            previews,
            new CalibrationMigrationConfirmation(),
            mock(CalibrationActivationService.class),
            mock(CourseEvaluationStatusService.class),
            identity,
            CourseMembershipFixtures.readOnlyTeacher());
    when(identity.requirePermittedUserOrService())
        .thenReturn(new CallerIdentity("gateway", UUID.randomUUID(), null, null));

    CourseMembershipFixtures.assertWriteForbidden(
        () -> controller.preview(UUID.randomUUID(), UUID.randomUUID()));

    verifyNoInteractions(previews);
  }
}
