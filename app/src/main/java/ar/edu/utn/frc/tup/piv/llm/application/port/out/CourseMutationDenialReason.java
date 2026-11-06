package ar.edu.utn.frc.tup.piv.llm.application.port.out;

/**
 * Motivos por los cuales una membresía de Courses no puede mutar un
 * curso. Única fuente de verdad de {@code params.reason} de la 403 de
 * autorización; su orden coincide con mutationDenial.
 */
public enum CourseMutationDenialReason {
  /** El actor no posee rol registrado en la cohorte (o la membresía es nula). */
  SIN_ROL_EN_COHORTE,
  /** La cohorte no está en estado activo o borrador (ACTIVE, ACTIVO o DRAFT). */
  ESTADO_COHORTE_NO_ACTIVA,
  /** Courses informa explícitamente can_read = false. */
  SIN_PERMISO_LECTURA,
  /** Rol docente pero Courses restringe la mutación (can_write = false o null). */
  SOLO_LECTURA_SIN_ESCRITURA,
  /** El rol del actor no pertenece a los roles con permiso de mutación. */
  ROL_NO_AUTORIZADO
}
