package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

/** Dónde está una fuente propia: solo {@link #READY} se puede preguntar. */
public enum NotebookSourceState {
  /** Esperando que el worker la lea. */
  QUEUED,
  /** El worker la está leyendo. */
  RUNNING,
  /** Leída y lista para preguntarle. */
  READY,
  /** No se pudo leer; ver el motivo. */
  FAILED
}
