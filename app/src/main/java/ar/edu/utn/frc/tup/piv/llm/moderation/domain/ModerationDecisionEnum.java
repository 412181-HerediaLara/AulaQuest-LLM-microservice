package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Estado canónico de la decisión de moderación según contrato RF-CHT-09 y HU
 * LLM-S11-H01. */
public enum ModerationDecisionEnum {
  /** El mensaje pasó todos los detectores y se entrega sin cambios. */
  ALLOW,
  /** El mensaje fue rechazado y genera un incidente de bloqueo. */
  BLOCK,
  /** No se pudo evaluar el mensaje (degradación) y queda pendiente de reintento. */
  PENDING,
  /** No se pudo evaluar el mensaje y queda pendiente de revisión manual. */
  PENDING_REVIEW
}
