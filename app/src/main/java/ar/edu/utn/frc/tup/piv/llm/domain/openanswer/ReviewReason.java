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
  /** Con IA: la similitud con el material sugiere aceptarla; el docente confirma. */
  SEMANTIC_MATCH,
  /** Con IA: la similitud queda bajo el umbral de rechazo; el docente confirma. */
  SEMANTIC_MISMATCH,
  /** Con IA: en la zona gris decidió el modelo juez con confianza suficiente. */
  JUDGED_CONFIDENT,
  /** Con IA: el modelo juez no estuvo seguro; la decide el docente. */
  JUDGED_LOW_CONFIDENCE
}
