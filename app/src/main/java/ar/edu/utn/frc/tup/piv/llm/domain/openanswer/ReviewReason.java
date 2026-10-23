package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

/**
 * Motivo por el que una corrección de pregunta abierta queda para el docente
 * (LLM-EP12-H01 y H02). Le dice qué mirar primero; nunca es una nota.
 */
public enum ReviewReason {
  /** La respuesta cubre los términos clave del material. */
  FULL_COVERAGE,
  /** Franja de duda: puede ser una paráfrasis que las reglas no reconocen. */
  PARTIAL_COVERAGE,
  /** Casi no usa los términos clave, o no llega al mínimo de largo. */
  NO_COVERAGE,
  /** No hay material de referencia que respalde la pregunta. */
  NO_SUPPORT,
  /** Con IA: la respuesta cumple la rúbrica del docente (2026-10-23). */
  RUBRIC_MET,
  /** Con IA: no cumple la rúbrica; el puntaje puede reconocer una parte. */
  RUBRIC_NOT_MET,
  /** Similitud, hasta la 4.14.0: solo en respuestas guardadas. */
  SEMANTIC_MATCH,
  /** Similitud, hasta la 4.14.0: solo en respuestas guardadas. */
  SEMANTIC_MISMATCH,
  /** Juez, hasta la 4.14.0: solo en respuestas guardadas. */
  JUDGED_CONFIDENT,
  /** Juez, hasta la 4.14.0: solo en respuestas guardadas. */
  JUDGED_LOW_CONFIDENCE
}
