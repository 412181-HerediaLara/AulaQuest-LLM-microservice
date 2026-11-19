package ar.edu.utn.frc.tup.piv.llm.domain.baseguide;

/** De dónde sale una versión de la guía base. */
public enum BaseGuideSource {
  /** Copia de la versión de plataforma (la semilla). */
  PLATFORM,
  /** Texto guardado por el administrador de la organización. */
  ORGANIZATION,
  /** Vuelta a una versión anterior: una versión nueva igual a la elegida. */
  REVERT
}
