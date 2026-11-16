package ar.edu.utn.frc.tup.piv.llm.domain.policy;

/** Período en el que se mide el tope de respaldo a la organización. */
public enum FallbackCapPeriod {
  /** Mes calendario. */
  MONTH,
  /** Semana calendario. */
  WEEK,
  /** Toda la vida del curso. */
  COURSE
}
