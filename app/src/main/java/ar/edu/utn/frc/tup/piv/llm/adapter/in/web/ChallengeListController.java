package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.ChallengeResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeListService;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Lista de desafíos de la cohorte (pedida a Desafíos) para elegir cuál calibrar. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/challenges")
public class ChallengeListController {
  /** Caso de uso de listado. */
  private final ChallengeListService service;
  /** Resuelve la identidad humana del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /**
   * @param serviceParam caso de uso de listado
   * @param authorizationParam resolución de identidad humana
   * @param courseAuthorizationParam autorización docente sobre el curso
   */
  public ChallengeListController(ChallengeListService serviceParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization courseAuthorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /** Lista todos los desafíos del curso, sin filtrar por estado ni por calibración.
   * @param courseId curso/cohorte a consultar
   * @return desafíos de la cohorte */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "llm.golden-set.read", legacyRoles = {"ADMIN", "GESTOR", "PROFESSOR"})
  @GetMapping
  public ChallengePage list(@PathVariable UUID courseId) {
    var actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return new ChallengePage(
        service.list(courseId, actor).stream().map(ChallengeResponse::from).toList());
  }

  /** @param items desafíos de la cohorte */
  public record ChallengePage(List<ChallengeResponse> items) { }
}
