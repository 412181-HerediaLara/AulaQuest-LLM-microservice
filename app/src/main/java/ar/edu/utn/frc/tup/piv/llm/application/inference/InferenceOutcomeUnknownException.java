package ar.edu.utn.frc.tup.piv.llm.application.inference;

/** El pedido salió y no hubo respuesta (timeout, conexión cortada): pudo
 * haberse cobrado. Se reconcilia; nunca se vuelve a enviar a ciegas. */
public class InferenceOutcomeUnknownException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param message qué se sabe, sin el pedido */
  public InferenceOutcomeUnknownException(String message) {
    super(message);
  }

  /** @param message qué se sabe, sin el pedido
   * @param cause falla original */
  public InferenceOutcomeUnknownException(String message, Throwable cause) {
    super(message, cause);
  }
}
