package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

/** Cómo se califica un desafío del curso: de dónde sale la calibración que lo rige. */
public enum ChallengeGoverning {
  /** Sigue la calibración activa del curso. */
  INHERITS,
  /** Tiene una calibración propia vigente. */
  OWN,
  /** Quedó fijo con la calibración con la que se calificó el primer intento. */
  FROZEN
}
