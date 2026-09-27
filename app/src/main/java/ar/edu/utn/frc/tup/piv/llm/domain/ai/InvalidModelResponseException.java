package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** La respuesta del adaptador no cumple el schema estricto de salida (H10·CA4)
 * — nunca se propaga como si fuera válida. */
public class InvalidModelResponseException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param message detalle de por qué la respuesta no cumple el schema */
  public InvalidModelResponseException(String message) {
    super(message);
  }

  /** @param message detalle de por qué la respuesta no cumple el schema
   * @param cause causa original del fallo de parseo/validación */
  public InvalidModelResponseException(String message, Throwable cause) {
    super(message, cause);
  }
}
