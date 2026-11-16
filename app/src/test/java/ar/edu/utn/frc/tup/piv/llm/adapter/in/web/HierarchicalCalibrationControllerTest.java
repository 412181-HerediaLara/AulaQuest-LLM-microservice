package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.ChallengeCalibrationDraftRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.ChallengeCalibrationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.RebaseRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationHierarchyService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMetricsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationRebaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeCalibrationService;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeOverlay;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.DimensionMetric;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HierarchicalCalibrationControllerTest {
  @Test
  void everyHandlerAuthorizesTheCourse() {
    var challenges = mock(ChallengeCalibrationService.class);
    var hierarchy = mock(CalibrationHierarchyService.class);
    var rebase = mock(CalibrationRebaseService.class);
    var metrics = mock(CalibrationMetricsService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = new HierarchicalCalibrationController(challenges, hierarchy, rebase, metrics, identity, courses);
    UUID course = UUID.randomUUID(), challenge = UUID.randomUUID(), run = UUID.randomUUID();
    var actor = new CallerIdentity("gateway", UUID.randomUUID(), "req", "trace");
    var overlay = new ChallengeOverlay(UUID.randomUUID(), course, challenge, UUID.randomUUID(), "READY", 1, "INHERITED");
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(challenges.create(any(), any(), any(), any())).thenReturn(overlay);
    when(challenges.update(any(), any(), any(), any())).thenReturn(overlay);
    when(rebase.rebase(any(), any(), any(), anyLong(), any())).thenReturn(overlay);
    when(hierarchy.overlay(course, challenge)).thenReturn(overlay);
    when(metrics.find(run)).thenReturn(List.of());
    controller.create(course, new ChallengeCalibrationRequest(challenge, run, null));
    controller.draft(course, challenge, new ChallengeCalibrationDraftRequest(List.of(), List.of(), null));
    controller.rebase(course, challenge, new RebaseRequest(run, 1));
    controller.review(course, challenge);
    controller.metrics(course, run);
    verify(courses, org.mockito.Mockito.times(3)).requireCourseMutation(course, actor);
    verify(courses, org.mockito.Mockito.times(2)).requireCourseTeacher(course, actor);
  }

  @Test
  void readOnlyProfessorCannotMutateChallengeCalibration() {
    var challenges = mock(ChallengeCalibrationService.class);
    var hierarchy = mock(CalibrationHierarchyService.class);
    var rebase = mock(CalibrationRebaseService.class);
    var metrics = mock(CalibrationMetricsService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = new HierarchicalCalibrationController(challenges, hierarchy, rebase, metrics, identity, courses);
    UUID course = UUID.randomUUID(), challenge = UUID.randomUUID(), run = UUID.randomUUID();
    var actor = new CallerIdentity("gateway", UUID.randomUUID(), "req", "trace");
    when(identity.requirePermittedUser()).thenReturn(actor);
    org.mockito.Mockito.doThrow(new org.springframework.web.server.ResponseStatusException(
            org.springframework.http.HttpStatus.FORBIDDEN, "El actor no tiene permisos de escritura en este curso"))
        .when(courses).requireCourseMutation(course, actor);

    org.assertj.core.api.Assertions.assertThatThrownBy(() ->
        controller.create(course, new ChallengeCalibrationRequest(challenge, run, null)))
        .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
        .hasMessageContaining("El actor no tiene permisos de escritura en este curso");

    org.assertj.core.api.Assertions.assertThatThrownBy(() ->
        controller.draft(course, challenge, new ChallengeCalibrationDraftRequest(List.of(), List.of(), null)))
        .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
        .hasMessageContaining("El actor no tiene permisos de escritura en este curso");

    org.assertj.core.api.Assertions.assertThatThrownBy(() ->
        controller.rebase(course, challenge, new RebaseRequest(run, 1)))
        .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
        .hasMessageContaining("El actor no tiene permisos de escritura en este curso");
  }

  @Test
  void metricsIncludeTheGlobalRubricDimensions() {
    var challenges = mock(ChallengeCalibrationService.class);
    var hierarchy = mock(CalibrationHierarchyService.class);
    var rebase = mock(CalibrationRebaseService.class);
    var metrics = mock(CalibrationMetricsService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = new HierarchicalCalibrationController(challenges, hierarchy, rebase, metrics, identity, courses);
    UUID course = UUID.randomUUID(), run = UUID.randomUUID(), caseId = UUID.randomUUID();
    when(identity.requirePermittedUser())
        .thenReturn(new CallerIdentity("gateway", UUID.randomUUID(), "req", "trace"));
    when(metrics.findDimensions(course, run))
        .thenReturn(List.of(new DimensionMetric(run, caseId, "PROGRESSION",
            java.math.BigDecimal.valueOf(90), java.math.BigDecimal.valueOf(60),
            java.math.BigDecimal.valueOf(30), java.math.BigDecimal.TEN, true)));

    var response = controller.metrics(course, run);

    org.assertj.core.api.Assertions.assertThat(response.metrics()).hasSize(1);
    var item = response.metrics().get(0);
    org.assertj.core.api.Assertions.assertThat(item.dimension()).isEqualTo("PROGRESSION");
    org.assertj.core.api.Assertions.assertThat(item.subcriterionId()).isNull();
    org.assertj.core.api.Assertions.assertThat(item.absoluteError())
        .isEqualByComparingTo("30");
    org.assertj.core.api.Assertions.assertThat(item.threshold()).isEqualByComparingTo("10");
  }
}
