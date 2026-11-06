package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.UUID;
import org.springframework.security.core.context.SecurityContextHolder;

/** Pregunta a Cursos si el usuario es docente activo de la cohorte
 * (LLM-003). Un 403 de Cursos niega y un 503 se propaga: nunca concede
 * cuando Cursos falla. */
final class ModerationTeacherMembership {

  /** Membresía por cohorte en Cursos; {@code null} niega siempre. */
  private final CourseMembershipPort memberships;

  /** @param membershipsParam membresía por cohorte en Cursos */
  ModerationTeacherMembership(CourseMembershipPort membershipsParam) {
    this.memberships = membershipsParam;
  }

  /** @param courseId cohorte a validar
   * @param userId usuario resuelto del contexto de seguridad
   * @return si Cursos confirma un rol docente activo en la cohorte */
  boolean teaches(String courseId, String userId) {
    UUID course = uuidOrNull(courseId);
    GatewayCallerDetails details =
        GatewayIdentitySupport.detailsOf(SecurityContextHolder.getContext().getAuthentication());
    UUID user = uuidOrNull(details.delegatedUser() != null ? details.delegatedUser() : userId);
    if (memberships == null || course == null || user == null) {
      return false;
    }
    CallerIdentity caller = CallerIdentity.ofUser(user, details.requestId(), details.traceparent());
    try {
      return memberships.membership(course, user, caller).isActiveCourseTeacher();
    } catch (CodedException rejected) {
      if (CatalogCodes.FORBIDDEN.equals(rejected.code())) {
        return false;
      }
      throw rejected;
    }
  }

  private static UUID uuidOrNull(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(value.trim());
    } catch (IllegalArgumentException notUuid) {
      return null;
    }
  }
}
