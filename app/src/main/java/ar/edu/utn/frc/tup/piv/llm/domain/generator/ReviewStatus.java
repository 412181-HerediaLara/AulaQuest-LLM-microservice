package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Estado de revisión docente asignado a una pregunta en el borrador de evaluación.
 */
public enum ReviewStatus {
  /** Pregunta pendiente de dictamen por parte del docente. */
  PENDING,
  /** Pregunta aprobada para formar parte de la evaluación. */
  APPROVED,
  /** Pregunta descartada por el docente. */
  DISCARDED
}
