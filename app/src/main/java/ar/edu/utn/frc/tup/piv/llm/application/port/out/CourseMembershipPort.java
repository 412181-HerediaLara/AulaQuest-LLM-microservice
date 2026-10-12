package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;

/** Boundary owned by courses-service. Tema 07 never derives course membership
 * from browser headers or local demo data. */
public interface CourseMembershipPort {
  /** Resuelve el rol y estado de membresía de un usuario en un curso/cohorte,
   * consultando courses-service (nunca headers del navegador ni datos demo.
   * @param courseCohortId id del curso/cohorte
   * @param userId id del usuario cuya membresía se consulta
   * @param caller identidad del llamador, para autorización/trazabilidad
   * @return rol y estado de membresía del usuario en el curso */
  Membership membership(UUID courseCohortId, UUID userId, CallerIdentity caller);

  /** Rol y estado de un usuario dentro de un curso/cohorte.
   * @param role rol del usuario en el curso (p. ej. TEACHER/DOCENTE
   * @param status estado de la membresía (p. ej. ACTIVE/ACTIVO) */
  record Membership(String role, String status) {
    /** @return true si el usuario es alumno con membresía activa en el curso */
    public boolean isActiveStudent() {
      return status != null
          && ("ACTIVE".equalsIgnoreCase(status) || "ACTIVO".equalsIgnoreCase(status))
          && role != null
          && ("STUDENT".equalsIgnoreCase(role) || "ALUMNO".equalsIgnoreCase(role));
    }

    /** @return true si el usuario es docente con membresía activa en el curso */
    public boolean isActiveTeacher() {
      return status != null
          && ("ACTIVE".equalsIgnoreCase(status) || "ACTIVO".equalsIgnoreCase(status))
          && role != null
          && ("TEACHER".equalsIgnoreCase(role) || "DOCENTE".equalsIgnoreCase(role));
    }

    /** @return true si es PROFESSOR activo, el único rol que opera el generador */
    public boolean isActiveGenerationTeacher() {
      return status != null
          && ("ACTIVE".equalsIgnoreCase(status) || "ACTIVO".equalsIgnoreCase(status))
          && "PROFESSOR".equalsIgnoreCase(role);
    }
  }
}
