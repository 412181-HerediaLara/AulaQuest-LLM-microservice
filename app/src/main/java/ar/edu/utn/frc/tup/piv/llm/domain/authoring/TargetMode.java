package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Cómo se fija el objetivo de cada dimensión de un caso generado
 * (`llm.golden-set-proposal.target-mode`). */
public enum TargetMode {
  /** Un puntaje exacto por dimensión dentro de la banda del nivel (plantilla v5). */
  EXACT,
  /** Un nivel por dimensión (bajo, medio o alto): el objetivo es la nota del
   * ancla de ese nivel y el generador recibe su conducta y su ejemplo
   * (plantilla v6). */
  LEVELS
}
