package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.PendingEvaluationCountResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.PendingEvaluationAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.PendingEvaluationCountService;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** El servicio de cursos consulta cuántos intentos de un curso siguen sin
 * nota antes de cerrarlo (US #4996). No devuelve datos de alumnos. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}")
public class CoursePendingEvaluationCountController {
  /** Conteo de intentos sin nota del curso. */
  private final PendingEvaluationCountService pending;
  /** Validación del servicio llamador y su scope. */
  private final PendingEvaluationAuthorization authorization;

  /** @param pendingParam conteo de intentos sin nota
   * @param authorizationParam validación del servicio llamador */
  public CoursePendingEvaluationCountController(
      PendingEvaluationCountService pendingParam,
      PendingEvaluationAuthorization authorizationParam) {
    this.pending = pendingParam;
    this.authorization = authorizationParam;
  }

  /** Un curso inexistente responde cero: este servicio no conoce los cursos.
   * @param courseId cohorte del curso a consultar
   * @return cantidad de intentos sin nota y fecha del más antiguo */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.evaluation.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {"llm.evaluation.pending.read"})
  @GetMapping("/pending-evaluations/count")
  public PendingEvaluationCountResponse count(@PathVariable UUID courseId) {
    var caller = authorization.require();
    return PendingEvaluationCountResponse.from(pending.countFor(courseId, caller));
  }
}
