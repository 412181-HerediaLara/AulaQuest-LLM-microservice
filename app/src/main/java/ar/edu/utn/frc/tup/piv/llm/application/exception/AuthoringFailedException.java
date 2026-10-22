package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** The request failed with a stable, safe code. */
public final class AuthoringFailedException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Stable failure code. */
  private final String code;

  /** @param codeParam stable failure code */
  public AuthoringFailedException(String codeParam) {
    super("The ChangeSet request failed");
    this.code = codeParam;
  }

  /** @return stable failure code */
  public String code() {
    return code;
  }
}
