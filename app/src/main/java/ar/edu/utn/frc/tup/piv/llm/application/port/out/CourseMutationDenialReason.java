package ar.edu.utn.frc.tup.piv.llm.application.port.out;

/**
 * Motivos por los cuales una membresía de Courses no puede mutar un
 * curso. Única fuente de verdad de {@code params.reason} de la 403 de
 * autorización; el orden de evaluación lo fija mutationDenial.
 */
public enum CourseMutationDenialReason {
  /** El actor no posee rol registrado en la cohorte (o la membresía es nula). */
  NO_COHORT_ROLE,
  /** La cohorte no está en estado activo o borrador (ACTIVE, ACTIVO o DRAFT). */
  COHORT_NOT_ACTIVE,
  /** Courses informa explícitamente can_read = false. */
  NO_READ_PERMISSION,
  /** Rol docente pero Courses restringe la mutación (can_write = false o null). */
  READ_ONLY_NO_WRITE,
  /** El rol del actor no pertenece a los roles con permiso de mutación. */
  ROLE_NOT_AUTHORIZED
}
