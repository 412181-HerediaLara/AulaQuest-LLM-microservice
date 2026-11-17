package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

/** Quién produjo un turno. */
public enum CopilotAuthor {
  /** El docente (mensaje o edición manual). */
  TEACHER,
  /** El copiloto (respuesta del modelo o cambio que propuso). */
  COPILOT
}
