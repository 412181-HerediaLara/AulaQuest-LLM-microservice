package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** La clave de idempotencia ya se usó para un pedido distinto. */
public final class IdempotencyKeyReusedException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Crea la excepción con el motivo para el cliente. */
  public IdempotencyKeyReusedException() {
    super("La clave de idempotencia ya se usó con otro pedido");
  }
}
