package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Por qué el docente revisa una nota (US #4424). */
public enum CorrectionOrigin {
  /** Resuelve una apelación del alumno. */
  APPEAL,
  /** Revisión del docente por muestreo de auditoría. */
  AUDIT_SAMPLE,
  /** Revisión de una nota de baja confianza. */
  LOW_CONFIDENCE
}
