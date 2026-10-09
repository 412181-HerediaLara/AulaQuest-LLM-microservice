package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Resultado de la revisión del docente (US #4424). */
public enum CorrectionOutcome {
  /** El docente cambió la nota y las dimensiones. */
  CORRECTED,
  /** El docente revisó y mantuvo la nota. */
  UPHELD
}
