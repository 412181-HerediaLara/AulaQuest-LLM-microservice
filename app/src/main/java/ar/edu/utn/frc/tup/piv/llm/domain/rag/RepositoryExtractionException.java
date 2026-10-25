package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Fallo al resolver o descargar un repositorio de GitHub. El adaptador
 * traduce el status HTTP a este tipo para que el clasificador de fallos decida
 * si el trabajo se reintenta o termina en dead-letter. */
public class RepositoryExtractionException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Status HTTP observado, o {@code 0} si el fallo fue de red. */
  private final int status;

  /** @param reference referencia del repositorio que falló
   * @param httpStatus status HTTP observado, o {@code 0} si no hubo respuesta */
  public RepositoryExtractionException(String reference, int httpStatus) {
    super("No se pudo extraer el repositorio (" + httpStatus + "): " + reference);
    this.status = httpStatus;
  }

  /** @param reference referencia del repositorio que falló
   * @param httpStatus status HTTP observado, o {@code 0} si no hubo respuesta
   * @param cause causa original del fallo */
  public RepositoryExtractionException(String reference, int httpStatus, Throwable cause) {
    super("No se pudo extraer el repositorio (" + httpStatus + "): " + reference, cause);
    this.status = httpStatus;
  }

  /** @return status HTTP observado, o {@code 0} si el fallo fue de red */
  public int httpStatus() {
    return status;
  }
}
