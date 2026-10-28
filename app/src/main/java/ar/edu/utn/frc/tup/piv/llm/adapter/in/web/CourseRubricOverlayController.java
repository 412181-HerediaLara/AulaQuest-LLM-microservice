package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.CourseOverlayItemResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeRubricOverlayService;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Vista global de los overlays de rúbrica por desafío de un curso. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}")
public class CourseRubricOverlayController {
  /** Orquesta la consulta de overlays de rúbrica por desafío. */
  private final ChallengeRubricOverlayService overlayService;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /**
   * @param overlayServiceParam servicio de overlays de rúbrica por desafío.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre el curso.
   */
  public CourseRubricOverlayController(
      ChallengeRubricOverlayService overlayServiceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam) {
    this.overlayService = overlayServiceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /**
   * Lista los overlays de rúbrica de todos los desafíos del curso.
   *
   * @param courseId curso a consultar.
   * @return página con los overlays del curso.
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/rubric-overlays")
  public CourseOverlayPage list(@PathVariable UUID courseId) {
    var actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return new CourseOverlayPage(
        overlayService.listAllByCourse(courseId).stream()
            .map(CourseOverlayItemResponse::from)
            .toList());
  }

  /**
   * @param items overlays de rúbrica de los desafíos del curso.
   */
  public record CourseOverlayPage(List<CourseOverlayItemResponse> items) { }
}
