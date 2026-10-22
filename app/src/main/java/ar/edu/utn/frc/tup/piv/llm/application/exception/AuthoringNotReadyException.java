package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** El ChangeSet todavía se está generando. */
public final class AuthoringNotReadyException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Crea la excepción con su detalle seguro. */
  public AuthoringNotReadyException() {
    super("El ChangeSet todavía no está listo");
  }
}
