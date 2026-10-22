package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** El pedido venció sin entregar un ChangeSet. */
public final class AuthoringExpiredException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Crea la excepción con su detalle seguro. */
  public AuthoringExpiredException() {
    super("El pedido de ChangeSet venció");
  }
}
