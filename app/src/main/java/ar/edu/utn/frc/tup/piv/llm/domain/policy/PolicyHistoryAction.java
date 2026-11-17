package ar.edu.utn.frc.tup.piv.llm.domain.policy;

/** Qué le pasó a la política en un registro del historial. */
public enum PolicyHistoryAction {
  /** Cambio que rige en el momento. */
  CHANGED,
  /** Cambio programado para una fecha futura. */
  SCHEDULED,
  /** Un cambio programado empezó a regir. */
  APPLIED,
  /** Un cambio programado se canceló antes de regir. */
  CANCELLED,
  /** Excepción por curso dada de baja lógicamente. */
  REMOVED
}
