package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Severidad de un veredicto (contrato 1.2.0). {@code null} en el contrato es
 * PENDING o una decisión v1.1 anterior a la severidad. */
public enum ModerationSeverity {
  /** Se publica. */
  BAJA,
  /** Se bloquea; el alumno puede apelar en el chat. */
  MEDIA,
  /** Se bloquea y notificaciones avisa al docente. */
  ALTA
}
