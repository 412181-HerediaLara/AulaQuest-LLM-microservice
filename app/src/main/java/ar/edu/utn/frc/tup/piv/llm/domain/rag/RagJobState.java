package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Estado del ciclo de vida de un trabajo de ingesta asíncrona (HU 4477). */
public enum RagJobState {
  /** Encolado, a la espera de un worker. */
  QUEUED,
  /** Reclamado por un worker y en proceso. */
  RUNNING,
  /** Terminado con el material indexado. */
  SUCCEEDED,
  /** Error recuperable: el trabajo espera una acción (p.ej. corregir el material
   * o reintentar) y puede volver a la cola. */
  FAILED,
  /** Error permanente: el trabajo queda en la Dead-Letter Queue, sin reintentos. */
  DEAD_LETTER
}
