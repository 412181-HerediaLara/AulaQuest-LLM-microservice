package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** El archivo subido no es una fuente indexable (#669, CA3 de
 * `docs/historias/ep-09/h01.md`). Cada motivo trae su propio mensaje: el
 * docente tiene que saber qué corregir, no recibir un "archivo inválido"
 * indistinto. La capa `api` la traduce a 422 sin indexar nada. */
public class InvalidDocumentSourceException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param message motivo específico por el que el archivo no es indexable */
  public InvalidDocumentSourceException(String message) {
    super(message);
  }

  /** @param message motivo específico por el que el archivo no es indexable
   * @param cause causa original reportada por la librería extractora */
  public InvalidDocumentSourceException(String message, Throwable cause) {
    super(message, cause);
  }
}
