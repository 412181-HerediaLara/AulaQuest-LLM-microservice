package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** La respuesta del adaptador no cumple el schema estricto de salida (H10·CA4)
 * — nunca se propaga como si fuera válida. */
public class InvalidModelResponseException extends RuntimeException {
  /** Serialization identifier for this domain exception. */
  private static final long serialVersionUID = 1L;
  /** Hash of rejected response content, when calculated by the gateway. */
  private final String responseDigest;

  /** @param message detalle de por qué la respuesta no cumple el schema */
  public InvalidModelResponseException(String message) {
    this(message, null, null);
  }

  /** @param message detalle de por qué la respuesta no cumple el schema
   * @param cause causa original del fallo de parseo/validación */
  public InvalidModelResponseException(String message, Throwable cause) {
    this(message, cause, null);
  }

  /** @param message validation detail
   * @param cause original parsing or validation failure
   * @param responseHashParam SHA-256 of rejected response content */
  public InvalidModelResponseException(String message, Throwable cause, String responseHashParam) {
    super(message, cause);
    this.responseDigest = responseHashParam;
  }

  /** @return SHA-256 de la respuesta rechazada, si se calculó en el gateway */
  public String responseHash() {
    return responseDigest;
  }
}
