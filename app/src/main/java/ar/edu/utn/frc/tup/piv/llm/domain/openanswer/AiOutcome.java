package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

/**
 * Qué pasó con la IA en una corrección (registro 2026-10-23, D7). Distingue una
 * falla técnica de una IA que no correspondía: una falla nunca puede terminar en
 * nota, así que no se guarda por idempotencia y Tema 04 no la asienta sola.
 */
public enum AiOutcome {
  /** La IA corrigió con la rúbrica del docente. */
  APPLIED,
  /** La IA no correspondía: curso sin IA, camino apagado o respuesta sospechosa. */
  NOT_APPLIED,
  /** La IA debía corregir y no pudo; no dice por qué (proveedor, plazo, salida,
   * bolsa, cuota o modo del curso sin confirmar). */
  UNAVAILABLE
}
