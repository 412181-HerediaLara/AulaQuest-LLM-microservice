package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

/** Quién propone un parche. Las operaciones de juicio del docente solo las puede enviar {@link #TEACHER}. */
public enum CopilotPatchAuthor {
  /** El docente, por el chat o por edición manual. */
  TEACHER,
  /** El modelo del copiloto. */
  COPILOT
}
