package ar.edu.utn.frc.tup.piv.llm.application.service;

/** Clase de rúbrica soportada por el evaluador. */
public enum RubricKind {
  /** Rúbrica institucional sembrada (cinco dimensiones fijas). */
  DEFAULT_INSTITUTIONAL,
  /** Rúbrica modular personalizada del docente (N dimensiones libres). */
  MODULAR_CUSTOM
}
