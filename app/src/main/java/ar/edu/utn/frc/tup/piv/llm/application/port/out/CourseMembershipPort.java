package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.Optional;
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

  /** Rol, estado y permisos de un usuario dentro de un curso/cohorte.
   * @param role rol del usuario en el curso (p. ej. TEACHER, DOCENTE, PROFESSOR,
   *     GESTOR o PROFESSOR_READ_ONLY)
   * @param status estado de la membresía (p. ej. ACTIVE/ACTIVO)
   * @param canRead permiso de lectura que otorga Cursos, o null si no lo informa
   * @param canWrite permiso de escritura que otorga Cursos, o null si no lo informa */
  record Membership(String role, String status, Boolean canRead, Boolean canWrite) {

    /** Constructor de compatibilidad para quienes solo conocen rol y estado.
     * @param roleParam rol del usuario en el curso
     * @param statusParam estado de la membresía */
    public Membership(String roleParam, String statusParam) {
      this(roleParam, statusParam, null, null);
    }

    /** @return true si el usuario es alumno con membresía activa en el curso */
    public boolean isActiveStudent() {
      return status != null
          && ("ACTIVE".equalsIgnoreCase(status) || "ACTIVO".equalsIgnoreCase(status))
          && role != null
          && ("STUDENT".equalsIgnoreCase(role) || "ALUMNO".equalsIgnoreCase(role));
    }

    /** Docente con los roles reales: TEACHER, DOCENTE, PROFESSOR, GESTOR o
     * PROFESSOR_READ_ONLY, en una cohorte activa o en borrador. Lo usa
     * calibración.
     * @return true si es docente del curso, de escritura o solo lectura */
    public boolean isActiveCourseTeacher() {
      boolean active = ActiveStatus.forTeacher(status);
      String normalized = role == null ? "" : role.trim().toUpperCase(java.util.Locale.ROOT);
      boolean teacherRole = "TEACHER".equals(normalized) || "DOCENTE".equals(normalized)
          || "PROFESSOR".equals(normalized) || "GESTOR".equals(normalized)
          || "PROFESSOR_READ_ONLY".equals(normalized);
      return active && teacherRole && !Boolean.FALSE.equals(canRead);
    }

    /** @return true si es PROFESSOR activo, el único rol que opera el generador */
    public boolean isActiveGenerationTeacher() {
      return status != null
          && ("ACTIVE".equalsIgnoreCase(status) || "ACTIVO".equalsIgnoreCase(status))
          && "PROFESSOR".equalsIgnoreCase(role);
    }

    /** @return true si es docente con permiso de escritura en una cohorte
     *     activa o en borrador: los de solo lectura no mutan el curso */
    public boolean canMutate() {
      return mutationDenial().isEmpty();
    }

    /**
     * Motivo por el cual esta membresía no puede mutar el curso, vacío
     * cuando sí puede. Es la única fuente de verdad de las reglas de mutación:
     * {@link #canMutate()} lo deriva. Primero exige que haya rol, luego que la
     * cohorte esté activa o en borrador, luego que el rol sea docente y por
     * último los permisos: una {@code STUDENT} en una cohorte archivada se explica
     * como cohorte no activa, y en una activa como rol no autorizado.
     * @return motivo de rechazo, o vacío si la membresía puede mutar
     */
    public Optional<CourseMutationDenialReason> mutationDenial() {
      if (role == null || role.isBlank()) {
        return Optional.of(CourseMutationDenialReason.SIN_ROL_EN_COHORTE);
      }
      if (!ActiveStatus.forTeacher(status)) {
        return Optional.of(CourseMutationDenialReason.ESTADO_COHORTE_NO_ACTIVA);
      }
      String normalized = role.trim().toUpperCase(java.util.Locale.ROOT);
      boolean writer = "TEACHER".equals(normalized) || "DOCENTE".equals(normalized)
          || "PROFESSOR".equals(normalized) || "GESTOR".equals(normalized);
      if (!writer) {
        return Optional.of(CourseMutationDenialReason.ROL_NO_AUTORIZADO);
      }
      if (Boolean.FALSE.equals(canRead)) {
        return Optional.of(CourseMutationDenialReason.SIN_PERMISO_LECTURA);
      }
      if (!Boolean.TRUE.equals(canWrite)) {
        return Optional.of(CourseMutationDenialReason.SOLO_LECTURA_SIN_ESCRITURA);
      }
      return Optional.empty();
    }
  }
}
