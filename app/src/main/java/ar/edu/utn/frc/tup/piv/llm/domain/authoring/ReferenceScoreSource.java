package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** De dónde sale una nota de referencia de un caso del golden set (bundle v2).
 */
public enum ReferenceScoreSource {
  /** La puso el docente. */
  TEACHER,
  /** Puntaje objetivo con el que se generó el caso. */
  TARGET,
  /** El docente aceptó la nota que propuso el modelo. */
  MODEL_ACCEPTED
}
