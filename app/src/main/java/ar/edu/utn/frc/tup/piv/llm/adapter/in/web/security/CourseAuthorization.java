package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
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
   * @param headers cabeceras HTTP de la petición en curso.
   * @throws ResponseStatusException 403 si el actor no es docente activo del curso.
   */
  public void requireTeacher(UUID courseId, CallerIdentity actor, MultiValueMap<String, String> headers) {
    if (courseId == null
        || actor == null
        || actor.delegatedUserId() == null
        || !memberships.membership(courseId, actor.delegatedUserId(), actor).isActiveTeacher()) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "El actor no puede administrar este curso");
    }
  }
}
