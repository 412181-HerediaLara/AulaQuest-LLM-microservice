package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Fallo al descargar un material o su transcripción desde Cursos vía el
 * Gateway (HU 4477). El status HTTP observado deja que {@link
 * RagErrorClassifier} decida si el job se reintenta (5xx/red) o va a DLQ. */
public class CourseContentException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Status HTTP observado, o {@code 0} si no hubo respuesta (fallo de red). */
  private final int status;

  /** @param path ruta descargada
   * @param httpStatus status HTTP, o {@code 0} si no hubo respuesta
   * @param message causa legible */
  public CourseContentException(String path, int httpStatus, String message) {
    super(message + ": " + path);
    this.status = httpStatus;
  }

  /** @param path ruta descargada
   * @param httpStatus status HTTP, o {@code 0} si no hubo respuesta
   * @param cause causa original */
  public CourseContentException(String path, int httpStatus, Throwable cause) {
    super("No se pudo descargar '" + path + "' desde Cursos", cause);
    this.status = httpStatus;
  }

  /** @return status HTTP observado, o {@code 0} si no hubo respuesta */
  public int httpStatus() {
    return status;
  }
}
