package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Estado general del ciclo de vida de una versión del borrador de evaluación.
 */
public enum DraftStatus {
  /** Borrador abierto a modificaciones, revisiones y regeneraciones. */
  IN_REVIEW,
  /** Borrador consolidado e inmutable. */
  APPROVED
}
