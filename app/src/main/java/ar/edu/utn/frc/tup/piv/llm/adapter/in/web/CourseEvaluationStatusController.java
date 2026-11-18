package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.ActiveCalibrationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.ChallengeAssignmentResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.PendingEvaluationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CalibrationStatusAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluationStatusService;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Status for AI-usage evaluations only; this controller never exposes academic
 * grading. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}")
public class CourseEvaluationStatusController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";

  /** Consulta calibración activa, asignaciones y evaluaciones pendientes del
   * curso. */
  private final CourseEvaluationStatusService status;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization identity;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courses;

  /** Lectura de servicio de Cursos (#158); nula la deshabilita. */
  private final CalibrationStatusAuthorization statusReaders;

  /** @param statusParam servicio de estado de evaluación del curso.
   * @param identityParam resolución de identidad del llamador.
   * @param coursesParam autorización de rol docente sobre el curso. */
  public CourseEvaluationStatusController(
      CourseEvaluationStatusService statusParam,
      GoldenSetAuthorization identityParam,
      CourseAuthorization coursesParam) {
    this(statusParam, identityParam, coursesParam, null);
  }

  /** @param statusParam servicio de estado de evaluación del curso.
   * @param identityParam resolución de identidad del llamador.
   * @param coursesParam autorización de rol docente sobre el curso.
   * @param statusReadersParam lectura de servicio de Cursos (issue #158) */
  @org.springframework.beans.factory.annotation.Autowired
  public CourseEvaluationStatusController(
      CourseEvaluationStatusService statusParam,
      GoldenSetAuthorization identityParam,
      CourseAuthorization coursesParam,
      CalibrationStatusAuthorization statusReadersParam) {
    this.status = statusParam;
    this.identity = identityParam;
    this.courses = coursesParam;
    this.statusReaders = statusReadersParam;
  }

  /** Consulta la calibración actualmente activa del curso.
   * @param courseId curso a consultar.
   * @return 200 con la calibración activa, o 404 si el curso no tiene */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.evaluation.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {"llm.calibration.read", SERVICE_SCOPE})
  @GetMapping("/active-calibration")
  public ResponseEntity<ActiveCalibrationResponse> activeCalibration(
      @PathVariable UUID courseId) {
    authorizeStatus(courseId);
    return status
        .activeCalibration(courseId)
        .map(active -> ActiveCalibrationResponse.from(active, status.skillsOutdated(active)))
        .map(ResponseEntity::ok)
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  /** Lista las asignaciones de calibración por desafío del curso.
   * @param courseId curso a consultar.
   * @return página con las asignaciones del curso. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.evaluation.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {"llm.calibration.read", SERVICE_SCOPE})
  @GetMapping("/challenge-calibration-assignments")
  public AssignmentPage assignments(
      @PathVariable UUID courseId) {
    authorizeStatus(courseId);
    return new AssignmentPage(
        status.assignments(courseId).stream().map(ChallengeAssignmentResponse::from).toList());
  }

  /** Lista las evaluaciones pendientes del curso.
   * @param courseId curso a consultar.
   * @return página con las evaluaciones pendientes. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.evaluation.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/pending-evaluations")
  public PendingEvaluationPage pendingEvaluations(
      @PathVariable UUID courseId) {
    authorize(courseId);
    return new PendingEvaluationPage(
        status.pendingEvaluations(courseId).stream()
            .map(PendingEvaluationResponse::from)
            .toList());
  }

  // Cursos lee como servicio, sin docente ni membresía (#158).
  private void authorizeStatus(UUID courseId) {
    if (statusReaders != null && statusReaders.isCaller()) {
      statusReaders.require();
      return;
    }
    authorize(courseId);
  }

  private void authorize(UUID courseId) {
    var actor = identity.isHumanCaller() ? identity.requirePermittedUser() : identity.require();
    courses.requireCourseTeacher(courseId, actor);
  }

  public record AssignmentPage(List<ChallengeAssignmentResponse> items) { }

  public record PendingEvaluationPage(List<PendingEvaluationResponse> items) { }
}
