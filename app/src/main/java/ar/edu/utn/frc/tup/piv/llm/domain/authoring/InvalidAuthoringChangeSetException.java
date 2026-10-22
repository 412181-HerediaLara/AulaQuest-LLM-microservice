package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** The model response is not a valid schema v1 ChangeSet. */
public final class InvalidAuthoringChangeSetException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param detail safe rejection reason */
  public InvalidAuthoringChangeSetException(String detail) {
    super(detail);
  }

  /** @param detail safe rejection reason
   * @param cause parse error that is not exposed */
  public InvalidAuthoringChangeSetException(String detail, Throwable cause) {
    super(detail, cause);
  }
}
