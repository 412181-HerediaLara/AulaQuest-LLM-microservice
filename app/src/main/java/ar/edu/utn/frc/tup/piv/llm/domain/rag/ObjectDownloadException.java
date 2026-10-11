package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Fallo al descargar un material desde la URL prefirmada del almacenamiento
 * compartido (HU #3964 / T17). Nunca lleva la URL prefirmada en el mensaje: es
 * un secreto (contrato §5.2), así que solo expone el status observado y un
 * motivo corto, para que no llegue a logs ni a la DLQ. Es el par de
 * {@link CourseContentException}, que cubre las descargas por el API Gateway. */
public class ObjectDownloadException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Status HTTP observado, o {@code 0} si no hubo respuesta (fallo de red). */
  private final int status;

  /** @param reason motivo corto, sin la URL
   * @param httpStatus status HTTP, o {@code 0} si no hubo respuesta */
  public ObjectDownloadException(String reason, int httpStatus) {
    super(reason);
    this.status = httpStatus;
  }

  /** @param reason motivo corto, sin la URL
   * @param httpStatus status HTTP, o {@code 0} si no hubo respuesta
   * @param cause causa original, preservada para diagnóstico */
  public ObjectDownloadException(String reason, int httpStatus, Throwable cause) {
    super(reason, cause);
    this.status = httpStatus;
  }

  /** @return status HTTP observado, o {@code 0} si no hubo respuesta */
  public int httpStatus() {
    return status;
  }
}
