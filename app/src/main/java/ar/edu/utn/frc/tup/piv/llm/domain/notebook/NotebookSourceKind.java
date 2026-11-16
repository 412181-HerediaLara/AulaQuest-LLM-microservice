package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

/** Qué es una fuente propia del alumno. */
public enum NotebookSourceKind {
  /** Un archivo que el alumno subió. */
  FILE,
  /** Una página web pública. */
  LINK,
  /** Un video de YouTube, del que se lee su transcripción. */
  VIDEO,
  /** Una nota que el alumno escribió en el editor del cuaderno. */
  NOTE
}
