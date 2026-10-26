package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

/** Visibilidad de una plantilla comunitaria de evaluación. */
public enum PresetVisibility {
  /** Visible para cualquier docente autenticado. */
  PUBLIC,
  /** Visible solo para su autor. */
  PRIVATE,
  /** Visible para miembros del curso asociado. */
  COURSE
}
