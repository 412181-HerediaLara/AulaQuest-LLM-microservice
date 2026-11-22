package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.TeacherAttemptEvaluationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.TeacherEvaluationPageResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.TeacherEvaluationQuery;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.TeacherEvaluationQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.service.TeacherEvaluationQueryService.Filter;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** El docente consulta las evaluaciones de su curso (US #4998). */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}")
public class TeacherEvaluationController {
  /** Historical scope accepted for Back Office service calls. */
  private static final String BACK_OFFICE_SCOPE = "llm.golden-set.manage";

  /** Permission and service scope for read operations. */
  private static final String EVALUATION_READ = "llm.evaluation.read";

  /** Consulta de evaluaciones del curso. */
  private final TeacherEvaluationQueryService evaluations;

  /** Resolves the caller: the human teacher or the delegating service. */
  private final GoldenSetAuthorization identity;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courses;

  /** @param evaluationsParam consulta de evaluaciones del curso
   * @param identityParam resolución de identidad del llamador
   * @param coursesParam autorización de rol docente sobre el curso */
  public TeacherEvaluationController(
      TeacherEvaluationQueryService evaluationsParam,
      GoldenSetAuthorization identityParam,
      CourseAuthorization coursesParam) {
    this.evaluations = evaluationsParam;
    this.identity = identityParam;
    this.courses = coursesParam;
  }

  /** Lista los intentos del curso, del más reciente al más antiguo.
   * @param courseId curso a consultar
   * @param query filtros (estado, rango de puntaje y duda de la IA) y página
   * @return la página de evaluaciones */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = EVALUATION_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {EVALUATION_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/evaluations")
  public TeacherEvaluationPageResponse list(
      @PathVariable UUID courseId, @ModelAttribute TeacherEvaluationQuery query) {
    authorize(courseId);
    var filter = new Filter(query.state(), query.minScore(), query.maxScore(), query.doubt());
    return TeacherEvaluationPageResponse.from(
        evaluations.list(courseId, filter, query.pageOrDefault(), query.sizeOrDefault()));
  }

  /** Detalle de un intento del curso, con la transcripción paginada.
   * @param courseId curso a consultar
   * @param attemptId intento consultado
   * @param page página de la transcripción, desde 0
   * @param size tamaño de página de la transcripción, de 1 a 100
   * @return el detalle del intento */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = EVALUATION_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {EVALUATION_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/attempts/{attemptId}/evaluation")
  public TeacherAttemptEvaluationResponse detail(
      @PathVariable UUID courseId,
      @PathVariable UUID attemptId,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    authorize(courseId);
    return TeacherAttemptEvaluationResponse.from(
        evaluations.detail(courseId, attemptId, page, size));
  }

  /** The teacher calls with their own gateway session; the Back Office keeps
   * its delegated service rule. Either way the actor must teach the course.
   * @param courseId course being read */
  private void authorize(UUID courseId) {
    var actor = identity.requirePermittedUserOrService();
    courses.requireCourseTeacher(courseId, actor);
  }
}
