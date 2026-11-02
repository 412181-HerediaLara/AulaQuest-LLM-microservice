package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Quién escribió los niveles y los casos de un bundle de rúbrica. */
public enum RubricAuthoringOrigin {
  /** Nuestra IA, después de la validación previa (modo A). */
  AI_ASSISTED,
  /** La IA externa del docente, pegada y validada (modo C). */
  EXTERNAL_AI,
  /** El docente, a mano: sin validación previa, sin bloqueo y sin IA. */
  MANUAL
}
