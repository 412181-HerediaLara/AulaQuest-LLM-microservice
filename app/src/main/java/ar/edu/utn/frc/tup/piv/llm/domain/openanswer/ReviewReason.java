package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

/**
 * Motivo por el que una corrección de pregunta abierta queda para el docente
 * (LLM-EP12-H01). Le dice qué mirar primero; nunca es una nota.
 */
public enum ReviewReason {
  /** La respuesta cubre los términos clave del material. */
  FULL_COVERAGE,
  /** Franja de duda: puede ser una paráfrasis que las reglas no reconocen. */
  PARTIAL_COVERAGE,
  /** Casi no usa los términos clave, o no llega al mínimo de largo. */
  NO_COVERAGE,
  /** No hay material de referencia que respalde la pregunta. */
  NO_SUPPORT
}
