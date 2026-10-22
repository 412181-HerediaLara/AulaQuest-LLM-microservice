package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Qué arma un trabajo del asistente del evaluador del tutor. */
public enum AuthoringJobKind {
  /** Prompt detallado a partir del prompt del docente y la rúbrica. */
  PROMPT_DRAFT,
  /** Casos de golden set con notas sugeridas por la IA. */
  GOLDEN_SET_PROPOSAL
}
