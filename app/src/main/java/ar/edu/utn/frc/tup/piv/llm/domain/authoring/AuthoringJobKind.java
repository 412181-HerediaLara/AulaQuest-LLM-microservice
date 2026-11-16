package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Qué arma un trabajo del asistente del evaluador del tutor. */
public enum AuthoringJobKind {
  /** Prompt detallado a partir del prompt del docente y la rúbrica. */
  PROMPT_DRAFT,
  /** Casos de golden set con notas sugeridas por la IA. */
  GOLDEN_SET_PROPOSAL,
  /** Validación previa barata: si el user prompt alcanza para generar. */
  RUBRIC_PREFLIGHT,
  /** Niveles de la rúbrica y casos de golden set de una sola vez (modo A). */
  RUBRIC_BUNDLE_PROPOSAL,
  /** Un turno del copiloto de calibración: el modelo propone el parche del borrador. */
  COPILOT_TURN
}
