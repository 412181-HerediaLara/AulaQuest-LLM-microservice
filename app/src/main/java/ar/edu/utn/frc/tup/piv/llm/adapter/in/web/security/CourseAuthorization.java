package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Authorizes course-scoped teacher operations against the owner: courses-service. */
@Component
public class CourseAuthorization {
  /** Consulta la membresía del actor en el curso contra courses-service. */
  private final CourseMembershipPort memberships;

  /** Si el usuario del Gateway también debe ser docente de la cohorte. */
  private final boolean requireMembership;

  /**
   * Con control de membresía por curso-cohorte para el usuario del Gateway.
   *
   * @param membershipsParam puerto de consulta de membresías de curso.
   */
  public CourseAuthorization(CourseMembershipPort membershipsParam) {
    this(membershipsParam, true);
  }

  /**
   * @param membershipsParam puerto de consulta de membresías de curso.
   * @param requireMembershipParam si el usuario debe ser docente de la cohorte.
   */
  @Autowired
  public CourseAuthorization(
      CourseMembershipPort membershipsParam,
      @Value("${llm.generator.require-membership:true}") boolean requireMembershipParam) {
    this.memberships = membershipsParam;
    this.requireMembership = requireMembershipParam;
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
   * Exige que el actor opere el generador: docente activo, no de solo lectura.
   * Al usuario del Gateway solo se lo exime con require-membership=false.
   *
   * @param courseId curso sobre el que se exige el rol.
   * @param actor identidad del llamador.
   * @throws ResponseStatusException 403 si el actor no puede operar el generador.
   */
  public void requireGenerationTeacher(UUID courseId, CallerIdentity actor) {
    if (!requireMembership && actor != null && actor.user()) {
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
}
