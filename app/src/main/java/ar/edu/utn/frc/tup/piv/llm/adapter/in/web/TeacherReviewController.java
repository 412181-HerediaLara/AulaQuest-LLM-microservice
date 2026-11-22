package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.AppealPageResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.CorrectionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.CorrectionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAppealService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationCorrectionService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** El docente lista las apelaciones y corrige una nota (US #4424). */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}")
public class TeacherReviewController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";

  /** Listado de apelaciones. */
  private final EvaluationAppealService appeals;

  /** Registro de correcciones. */
  private final EvaluationCorrectionService corrections;

  /** Resolves the caller: the human teacher or the delegating service. */
  private final GoldenSetAuthorization identity;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courses;

  /** @param appealsParam listado de apelaciones
   * @param correctionsParam registro de correcciones
   * @param identityParam resolución de identidad del llamador
   * @param coursesParam autorización de rol docente sobre el curso */
  public TeacherReviewController(
      EvaluationAppealService appealsParam,
      EvaluationCorrectionService correctionsParam,
      GoldenSetAuthorization identityParam,
      CourseAuthorization coursesParam) {
    this.appeals = appealsParam;
    this.corrections = correctionsParam;
    this.identity = identityParam;
    this.courses = coursesParam;
  }

  /** Lista las apelaciones del curso, de la más reciente a la más antigua.
   * @param courseId curso a consultar
   * @param status OPEN, RESOLVED o REJECTED; sin valor, todas
   * @param page página, desde 0
   * @param size tamaño de página, de 1 a 100
   * @return la página de apelaciones */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.evaluation.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/appeals")
  public AppealPageResponse list(
      @PathVariable UUID courseId,
      @RequestParam(required = false) String status,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    authorizeTeacher(courseId);
    return AppealPageResponse.from(appeals.list(courseId, status, page, size));
  }

  /** Corrige o confirma la nota de un intento del curso.
   * @param courseId curso del docente
   * @param attemptId intento a revisar
   * @param request origen, resultado, nota y dimensiones nuevas y motivo
   * @return la corrección registrada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.evaluation.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/attempts/{attemptId}/evaluation/corrections")
  @ResponseStatus(HttpStatus.CREATED)
  public CorrectionResponse correct(
      @PathVariable UUID courseId,
      @PathVariable UUID attemptId,
      @RequestBody CorrectionRequest request) {
    CallerIdentity actor = authorizeMutation(courseId);
    return CorrectionResponse.from(
        corrections.correct(courseId, attemptId, actor.delegatedUserId(), request.toCommand()));
  }

  /** The teacher calls with their own gateway session; the Back Office keeps
   * its delegated service rule. Either way the actor must teach the course.
   * @param courseId course being read
   * @return the authorized actor */
  private CallerIdentity authorizeTeacher(UUID courseId) {
    var actor = identity.requirePermittedUserOrService();
    courses.requireCourseTeacher(courseId, actor);
    return actor;
  }

  /** Same caller rule as {@link #authorizeTeacher(UUID)}, but the actor must
   * be able to write in the course (a read-only teacher cannot correct).
   * @param courseId course being corrected
   * @return the authorized actor, whose id signs the correction */
  private CallerIdentity authorizeMutation(UUID courseId) {
    var actor = identity.requirePermittedUserOrService();
    courses.requireCourseMutation(courseId, actor);
    return actor;
  }
}
