package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Tipo de resolución humana emitida por el docente (LLM-S12-H02 / EP-08). */
public enum ModerationResolutionType {
  /** El docente confirmó el bloqueo del mensaje. */
  CONFIRMED,
  /** El docente revirtió el bloqueo y el mensaje se entrega. */
  REVERSED
}
