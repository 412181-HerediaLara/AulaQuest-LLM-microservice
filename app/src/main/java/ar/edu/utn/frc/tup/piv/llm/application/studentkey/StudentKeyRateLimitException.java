package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** Per-student action rate limit. */
public final class StudentKeyRateLimitException extends CodedException {
  private static final long serialVersionUID = 1L;

  /** Action that was limited. */
  private final String limitedAction;
  /** Seconds until the action can be retried. */
  private final long retryAfterSeconds;

  /**
   * Creates the rejection.
   *
   * @param actionParam action limited
   * @param seconds seconds until retry
   */
  public StudentKeyRateLimitException(String actionParam, long seconds) {
    super(CatalogCodes.LLM_STUDENT_KEY_RATE_LIMITED, "Demasiados intentos. Intentalo más tarde.");
    if (seconds < 1 || !("SAVE".equals(actionParam) || "CONNECTION_TEST".equals(actionParam))) {
      throw new IllegalArgumentException("Invalid rate limit");
    }
    this.limitedAction = actionParam;
    this.retryAfterSeconds = seconds;
  }

  /**
   * Returns the limited action.
   *
   * @return action
   */
  public String action() {
    return limitedAction;
  }

  /**
   * Returns the wait before retrying.
   *
   * @return seconds
   */
  public long retryAfter() {
    return retryAfterSeconds;
  }
}
