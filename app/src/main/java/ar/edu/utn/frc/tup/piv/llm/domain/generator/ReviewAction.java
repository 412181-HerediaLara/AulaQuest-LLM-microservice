package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Acciones de revisión auditadas en el historial de eventos del borrador.
 */
public enum ReviewAction {
  /** Enunciado o respuesta modificada manualmente por el docente. */
  EDITED,
  /** Pregunta descartada. */
  DISCARDED,
  /** Pregunta aprobada individualmente. */
  APPROVED,
  /** Pregunta devuelta a estado pendiente. */
  RESTORED,
  /** Pregunta regenerada a través del modelo de lenguaje. */
  REGENERATED,
  /** Conjunto completo de preguntas del borrador aprobado. */
  SET_APPROVED,
  /** Nueva versión del borrador creada a partir de una aprobada. */
  VERSION_CREATED
}
