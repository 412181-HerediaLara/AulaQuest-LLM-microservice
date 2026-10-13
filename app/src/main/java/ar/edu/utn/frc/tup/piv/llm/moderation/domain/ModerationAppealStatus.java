package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Estados posibles del ciclo de vida de una apelación de moderación
 * (LLM-S12-H01 / EP-08). */
public enum ModerationAppealStatus {
  /** La apelación fue presentada y espera revisión docente. */
  PENDING_REVIEW,
  /** El docente confirmó el bloqueo apelado. */
  CONFIRMED,
  /** El docente revirtió el bloqueo apelado. */
  REVERSED
}
