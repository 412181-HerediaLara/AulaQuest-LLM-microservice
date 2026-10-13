package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

/** La Idempotency-Key ya se uso con otro contenido o sigue en curso (409). */
public class IdempotencyConflictException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param message que paso con la clave
   * @param cause error que lo origino */
  public IdempotencyConflictException(String message, Throwable cause) {
    super(message, cause);
  }
}
