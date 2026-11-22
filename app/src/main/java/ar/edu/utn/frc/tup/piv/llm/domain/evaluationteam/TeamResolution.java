package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

/** Cómo resolvió el equipo una dimensión. */
public enum TeamResolution {
  /** A y B coincidieron de nivel: vale A. */
  AGREED,
  /** Difirieron y el árbitro le dio la razón a A. */
  ARBITER_A,
  /** Difirieron y el árbitro le dio la razón a B. */
  ARBITER_B,
  /** El equipo no pudo decidir: la dimensión queda en duda. */
  DOUBT,
  /** El equipo estaba incompleto: se leyó solo con A. */
  SOLO_A
}
