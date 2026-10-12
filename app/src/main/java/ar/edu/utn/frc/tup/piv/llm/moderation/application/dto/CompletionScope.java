package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

/** Qué textos del corpus se completan (MOD-H10b). Nunca texto libre. */
public enum CompletionScope {
  /** Solo el set de calibración. */
  CALIBRATION,
  /** Solo el golden. */
  GOLDEN,
  /** Los dos sets. */
  ALL
}
