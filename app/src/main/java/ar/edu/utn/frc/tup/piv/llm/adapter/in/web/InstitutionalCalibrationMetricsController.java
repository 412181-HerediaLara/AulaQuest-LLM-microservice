package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.CalibrationMetricsResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMetricsService;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Métricas caso por caso de una corrida de calibración institucional. */
@RestController
@RequestMapping("${app.api.private-path}/admin/institutional-calibration")
public class InstitutionalCalibrationMetricsController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.institutional-calibration.manage";

  /** Métricas por caso. */
  private final CalibrationMetricsService calibrationMetrics;
  /** Identidad y permiso del llamador. */
  private final GoldenSetAuthorization authorization;

  /** @param metricsParam métricas por caso
   * @param authorizationParam identidad del llamador */
  public InstitutionalCalibrationMetricsController(CalibrationMetricsService metricsParam,
      GoldenSetAuthorization authorizationParam) {
    this.calibrationMetrics = metricsParam;
    this.authorization = authorizationParam;
  }

  /** Error de cada caso y dimensión de una corrida institucional (404 si no lo es).
   * @param runId corrida institucional
   * @return las métricas de la corrida
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/runs/{runId}/metrics")
  public CalibrationMetricsResponse metrics(@PathVariable UUID runId) {
    authorization.requireInstitutionalReader();
    var subcriteria = calibrationMetrics.findPlatform(runId).stream()
        .map(m -> new CalibrationMetricsResponse.MetricItem(m.runId(), m.caseId(), m.subcriterionId(),
            m.humanScore(), m.modelScore(), m.absoluteError(), m.threshold(), null, null, null));
    var dimensions = calibrationMetrics.findPlatformDimensions(runId).stream()
        .map(m -> new CalibrationMetricsResponse.MetricItem(m.runId(), m.caseId(), null,
            m.humanScore(), m.modelScore(), m.absoluteError(), m.threshold(), m.dimension(), m.unstable(),
            CalibrationMetricsResponse.TeamView.of(m.team())));
    return new CalibrationMetricsResponse(runId, Stream.concat(subcriteria, dimensions).toList());
  }
}
