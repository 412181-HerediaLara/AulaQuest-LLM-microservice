package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Fallo al descargar o limpiar el contenido de una URL externa (HU 4477,
 * T4481). El adaptador de Jsoup no filtra su excepción nativa: la traduce a
 * este tipo con el status HTTP observado para que {@link RagErrorClassifier}
 * decida si el fallo es transitorio (timeout, 5xx) o permanente (404, 403). */
public class HtmlExtractionException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Status HTTP observado, o {@code 0} si el fallo fue de red antes de
   * recibir respuesta (timeout, DNS, conexión rechazada). */
  private final int status;

  /** @param url URL que no se pudo extraer
   * @param httpStatusParam status HTTP observado, o {@code 0} si no hubo respuesta */
  public HtmlExtractionException(String url, int httpStatusParam) {
    super("No se pudo extraer el contenido de la URL (" + httpStatusParam + "): " + url);
    this.status = httpStatusParam;
  }

  /** @param url URL que no se pudo extraer
   * @param httpStatusParam status HTTP observado, o {@code 0} si no hubo respuesta
   * @param cause causa original del fallo */
  public HtmlExtractionException(String url, int httpStatusParam, Throwable cause) {
    super("No se pudo extraer el contenido de la URL (" + httpStatusParam + "): " + url, cause);
    this.status = httpStatusParam;
  }

  /** @return status HTTP observado, o {@code 0} si el fallo fue de red */
  public int httpStatus() {
    return status;
  }
}
