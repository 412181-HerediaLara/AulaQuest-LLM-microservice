package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** The request expired without delivering a ChangeSet. */
public final class AuthoringExpiredException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Creates the exception with its safe detail. */
  public AuthoringExpiredException() {
    super("The ChangeSet request expired");
  }
}
