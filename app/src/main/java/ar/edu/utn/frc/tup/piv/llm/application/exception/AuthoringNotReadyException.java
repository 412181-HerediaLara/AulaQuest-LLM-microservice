package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** The ChangeSet is still being generated. */
public final class AuthoringNotReadyException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Creates the exception with its safe detail. */
  public AuthoringNotReadyException() {
    super("The ChangeSet is not ready yet");
  }
}
