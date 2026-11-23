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
  NOTE,
  /** Un resumen en PDF que generó el profesor del cuaderno (SDD 22): se
   * descarga y ocupa un lugar del tope de archivos. */
  PDF;

  /** @return si cuenta para el tope de archivos (archivos subidos y PDFs generados) */
  public boolean countsAsFile() {
    return this == FILE || this == PDF;
  }
}
