package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Estado de un trabajo del asistente; igual que el Job del contrato. */
public enum AuthoringJobStatus {
  /** Esperando turno (o un reintento). */
  QUEUED,
  /** Lo tomó un worker. */
  RUNNING,
  /** Terminó con resultado. */
  COMPLETED,
  /** Terminó sin resultado, con su código. */
  FAILED
}
