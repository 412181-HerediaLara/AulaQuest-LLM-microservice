package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.CalibrationMetricsResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMetricsService;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Métricas de una corrida de calibración del curso (por caso y dimensión). */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseCohorteId}")
public class CalibrationRunMetricsController {
  /** Metrics query use case. */
  private final CalibrationMetricsService metricsService;
  /** Caller identity resolver. */
  private final GoldenSetAuthorization identity;
  /** Course membership authorization. */
  private final CourseAuthorization courses;

  CalibrationRunMetricsController(CalibrationMetricsService metricsParam,
      GoldenSetAuthorization identityParam, CourseAuthorization coursesParam) {
    metricsService = metricsParam;
    identity = identityParam;
    courses = coursesParam;
  }

  /** Reads safe metrics.
   * @param courseCohorteId course partition
   * @param runId calibration run
   * @return metrics response */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/calibrations/{runId}/metrics")
  public CalibrationMetricsResponse metrics(@PathVariable UUID courseCohorteId,
      @PathVariable UUID runId) {
    authorize(courseCohorteId);
    var domainMetrics = metricsService.find(courseCohorteId, runId);
    var metricItems = domainMetrics.stream()
        .map(m -> new CalibrationMetricsResponse.MetricItem(
            m.runId(),
            m.caseId(),
            m.subcriterionId(),
            m.humanScore(),
            m.modelScore(),
            m.absoluteError(),
            m.threshold(),
            null,
            null,
            null))
        .toList();
    var dimensionItems = metricsService.findDimensions(courseCohorteId, runId).stream()
        .map(m -> new CalibrationMetricsResponse.MetricItem(
            m.runId(),
            m.caseId(),
            null,
            m.humanScore(),
            m.modelScore(),
            m.absoluteError(),
            m.threshold(),
            m.dimension(),
            m.unstable(),
            CalibrationMetricsResponse.TeamView.of(m.team())))
        .toList();
    return new CalibrationMetricsResponse(
        runId, java.util.stream.Stream.concat(metricItems.stream(), dimensionItems.stream()).toList(),
        metricsService.findTeam(courseCohorteId, runId).map(CalibrationMetricsResponse.TeamRun::of).orElse(null),
        metricsService.findEffect(courseCohorteId, runId).map(CalibrationMetricsResponse.EffectRun::of).orElse(null));
  }

  private CallerIdentity authorize(UUID courseId) {
    CallerIdentity actor = identity.requirePermittedUser();
    courses.requireCourseTeacher(courseId, actor);
    return actor;
  }
}
