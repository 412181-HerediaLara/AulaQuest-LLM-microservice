package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Classified failure while generating a ChangeSet.
 * @param code stable code
 * @param detailSafe detail without secrets
 * @param retryable whether the worker may retry the job */
public final class AuthoringFailureException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Stable failure code. */
  private final String code;
  /** Client-safe detail. */
  private final String detailSafe;
  /** Whether the failure is transient. */
  private final boolean retryable;

  /**
   * @param codeParam stable code
   * @param detailSafeParam safe detail
   * @param retryableParam whether retry is allowed
   */
  public AuthoringFailureException(String codeParam, String detailSafeParam, boolean retryableParam) {
    super(detailSafeParam);
    this.code = codeParam;
    this.detailSafe = detailSafeParam;
    this.retryable = retryableParam;
  }

  /** @return stable failure code */
  public String code() {
    return code;
  }

  /** @return client-safe detail */
  public String detailSafe() {
    return detailSafe;
  }

  /** @return whether the worker may retry the job */
  public boolean retryable() {
    return retryable;
  }
}
