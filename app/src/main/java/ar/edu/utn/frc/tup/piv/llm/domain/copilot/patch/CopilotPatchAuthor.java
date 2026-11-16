package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

/** Quién propone un parche: el docente o el copiloto. */
public enum CopilotPatchAuthor {
  /** El docente, por el chat o por edición manual. */
  TEACHER,
  /** El modelo del copiloto. */
  COPILOT
}
