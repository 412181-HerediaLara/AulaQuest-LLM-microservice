package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Authorizes course-scoped teacher operations against the owner: courses-service. */
@Component
public class CourseAuthorization {
  /** Consulta la membresía del actor en el curso contra courses-service. */
  private final CourseMembershipPort memberships;

  /**
   * @param membershipsParam puerto de consulta de membresías de curso.
   */
  public CourseAuthorization(CourseMembershipPort membershipsParam) {
    this.memberships = membershipsParam;
  }

  /**
   * Exige que el actor sea docente activo del curso.
   *
   * @param courseId curso sobre el que se exige el rol.
   * @param actor identidad del llamador.
   * @throws ResponseStatusException 403 si el actor no es docente activo del curso.
   */
  public void requireTeacher(UUID courseId, CallerIdentity actor) {
    if (courseId == null
        || actor == null
        || actor.delegatedUserId() == null
        || !memberships.membership(courseId, actor.delegatedUserId(), actor).isActiveTeacher()) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "El actor no puede administrar este curso");
    }
  }

  /**
   * Exige que el actor opere el generador. Al usuario del Gateway no se
   * le consulta la membresía; la llamada de servicio se valida en cursos.
   *
   * @param courseId curso sobre el que se exige el rol.
   * @param actor identidad del llamador.
   * @throws ResponseStatusException 403 si el actor no puede operar el generador.
   */
  public void requireGenerationTeacher(UUID courseId, CallerIdentity actor) {
    if (isUserCaller(actor)) {
      return;
    }
    if (courseId == null
        || actor == null
        || actor.delegatedUserId() == null
        || !memberships
            .membership(courseId, actor.delegatedUserId(), actor)
            .isActiveGenerationTeacher()) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "El actor no puede administrar este curso");
    }
  }

  // El usuario del Gateway lleva su propio id como serviceId.
  private static boolean isUserCaller(CallerIdentity actor) {
    return actor != null
        && actor.delegatedUserId() != null
        && actor.delegatedUserId().toString().equals(actor.serviceId());
  }
}
