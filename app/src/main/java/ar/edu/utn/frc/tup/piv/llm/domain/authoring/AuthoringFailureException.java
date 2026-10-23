package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Classified failure while generating a ChangeSet. */
public final class AuthoringFailureException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Stable failure code. */
  private final String failureCode;
  /** Client-safe detail. */
  private final String safeDetail;
  /** Whether the failure is transient. */
  private final boolean retryAllowed;

  /**
   * @param codeParam stable code
   * @param detailSafeParam safe detail
   * @param retryableParam whether retry is allowed
   */
  public AuthoringFailureException(String codeParam, String detailSafeParam, boolean retryableParam) {
    this(codeParam, detailSafeParam, retryableParam, null);
  }

  /**
   * @param codeParam stable code
   * @param detailSafeParam safe detail
   * @param retryableParam whether retry is allowed
   * @param causeParam original failure
   */
  public AuthoringFailureException(
      String codeParam, String detailSafeParam, boolean retryableParam, Throwable causeParam) {
    super(detailSafeParam, causeParam);
    this.failureCode = codeParam;
    this.safeDetail = detailSafeParam;
    this.retryAllowed = retryableParam;
  }

  /** @return stable failure code */
  public String code() {
    return failureCode;
  }

  /** @return client-safe detail */
  public String detailSafe() {
    return safeDetail;
  }

  /** @return whether the worker may retry the job */
  public boolean retryable() {
    return retryAllowed;
  }
}
