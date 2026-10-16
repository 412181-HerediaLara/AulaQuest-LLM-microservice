package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** El pedido original con esa clave de idempotencia sigue en curso: 409. */
public final class RequestInProgressException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Crea la excepción conservando el error del registro de idempotencia.
   * @param cause error que detectó el pedido en curso */
  public RequestInProgressException(Throwable cause) {
    super("El pedido con esa clave de idempotencia sigue en curso", cause);
  }
}
