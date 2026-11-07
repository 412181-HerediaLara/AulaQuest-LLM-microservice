package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** El alumno activo del curso que llama por sí mismo: el chat del agente es
 * suyo y no lo abre ni un docente ni otro alumno. */
@Component
public class ActiveStudentAuthorization {
  /** Organización y delegación de la persona. */
  private final CourseAuthorization courses;
  /** Membresía de cursos, de la que es dueño courses-service. */
  private final CourseMembershipPort memberships;

  /** @param coursesParam organización y delegación
   * @param membershipsParam membresía de cursos */
  public ActiveStudentAuthorization(CourseAuthorization coursesParam, CourseMembershipPort membershipsParam) {
    this.courses = coursesParam;
    this.memberships = membershipsParam;
  }

  /** @param courseId cohorte consultada
   * @param actor alumno ya autenticado por la ruta
   * @return el mismo actor, ya verificado
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 403
   *     si no es alumno activo del curso, 503 si Cursos falla */
  public CallerIdentity require(UUID courseId, CallerIdentity actor) {
    courses.requireDelegatedPermission(courseId, actor);
    if (actor.delegatedUserId() == null
        || !memberships.membership(courseId, actor.delegatedUserId(), actor).isActiveStudent()) {
      throw LlmErrorCode.LLM_STUDENT_NOT_ACTIVE.exception("El actor no es un alumno activo del curso",
          Map.of("courseId", courseId.toString()));
    }
    return actor;
  }
}
