package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetUpdateProposalResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.GoldenSetUpdateProposalService;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Consulta de propuestas de actualización de golden-set. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/golden-set-update-proposals")
public class GoldenSetUpdateProposalController {
  /** Consulta propuestas de actualización de golden set generadas
   * automáticamente. */
  private final GoldenSetUpdateProposalService service;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** @param serviceParam servicio de propuestas de actualización de golden set.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre */
  public GoldenSetUpdateProposalController(
      GoldenSetUpdateProposalService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /** Lista las propuestas de actualización de golden set pendientes de revisión
   * del curso.
   * @param courseId curso a consultar.
   * @return propuestas pendientes del curso. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.golden-set.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping
  public List<GoldenSetUpdateProposalResponse> pending(
      @PathVariable UUID courseId) {
    var actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return service.pendingForCourse(courseId).stream()
        .map(GoldenSetUpdateProposalResponse::from)
        .toList();
  }
}
