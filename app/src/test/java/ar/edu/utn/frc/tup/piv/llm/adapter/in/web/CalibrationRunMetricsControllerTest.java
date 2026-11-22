package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMetricsService;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.DimensionMetric;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class CalibrationRunMetricsControllerTest {
  private final CalibrationMetricsService metrics = mock(CalibrationMetricsService.class);
  private final GoldenSetAuthorization identity = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final CalibrationRunMetricsController controller =
      new CalibrationRunMetricsController(metrics, identity, courses);
  private final UUID course = UUID.randomUUID();
  private final UUID run = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("gateway", UUID.randomUUID(), "req", "trace");

  @Test
  void metricsAuthorizeTheCourseTeacherAndListSubcriteriaAndDimensions() {
    UUID caseId = UUID.randomUUID(), subcriterion = UUID.randomUUID();
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(metrics.find(course, run)).thenReturn(List.of(new CalibrationMetric(run, caseId, subcriterion,
        BigDecimal.valueOf(80), BigDecimal.valueOf(70), BigDecimal.TEN, BigDecimal.TEN)));
    when(metrics.findDimensions(course, run)).thenReturn(List.of(new DimensionMetric(run, caseId, "PROGRESSION",
        BigDecimal.valueOf(90), BigDecimal.valueOf(60), BigDecimal.valueOf(30), BigDecimal.TEN, true, null)));

    var response = controller.metrics(course, run);

    verify(courses).requireCourseTeacher(course, actor);
    assertThat(response.runId()).isEqualTo(run);
    assertThat(response.metrics()).hasSize(2);
    var dimension = response.metrics().get(1);
    assertThat(dimension.dimension()).isEqualTo("PROGRESSION");
    assertThat(dimension.subcriterionId()).isNull();
    assertThat(dimension.absoluteError()).isEqualByComparingTo("30");
    assertThat(dimension.threshold()).isEqualByComparingTo("10");
  }

  @Test
  void aCallerWhoIsNotATeacherOfTheCourseGetsNoMetrics() {
    when(identity.requirePermittedUser()).thenReturn(actor);
    doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "No es docente del curso"))
        .when(courses).requireCourseTeacher(course, actor);

    assertThatThrownBy(() -> controller.metrics(course, run))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("No es docente del curso");
    verify(metrics, never()).find(course, run);
  }

  @Test
  void theResponseCarriesTheEffectOfThePackageOnlyWhenTheRunMeasuredIt() throws Exception {
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(metrics.find(course, run)).thenReturn(List.of());
    when(metrics.findDimensions(course, run)).thenReturn(List.of());
    var json = new com.fasterxml.jackson.databind.ObjectMapper();

    var without = controller.metrics(course, run);
    assertThat(without.effect()).isNull();
    assertThat(json.readTree(json.writeValueAsString(without)).has("effect")).isFalse();

    when(metrics.findEffect(course, run)).thenReturn(java.util.Optional.of(
        ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.compare(
            new ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Measurement(new BigDecimal("3.00"),
                new BigDecimal("0.7500")),
            new ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Measurement(new BigDecimal("8.50"), null))));
    var measured = json.readTree(json.writeValueAsString(controller.metrics(course, run))).path("effect");

    assertThat(measured.path("verdict").asText()).isEqualTo("ACERCA");
    assertThat(measured.path("difference").decimalValue()).isEqualByComparingTo("-5.50");
    assertThat(measured.path("with").path("distance").decimalValue()).isEqualByComparingTo("3.00");
    assertThat(measured.path("with").path("level_agreement").decimalValue()).isEqualByComparingTo("0.75");
    assertThat(measured.path("without").path("distance").decimalValue()).isEqualByComparingTo("8.50");
    assertThat(measured.path("without").has("level_agreement")).isFalse();
  }
}
