package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** Per-student action rate limit. */
public final class StudentKeyRateLimitException extends CodedException {
  private static final long serialVersionUID = 1L;
  private final String action;
  private final long retryAfter;

  /** @param actionParam action limited; @param seconds seconds until retry */
  public StudentKeyRateLimitException(String actionParam, long seconds) {
    super(CatalogCodes.LLM_STUDENT_KEY_RATE_LIMITED, "Demasiados intentos. Intentalo más tarde.");
    if (seconds < 1 || !("SAVE".equals(actionParam) || "CONNECTION_TEST".equals(actionParam))) {
      throw new IllegalArgumentException("Invalid rate limit");
    }
    this.action = actionParam;
    this.retryAfter = seconds;
  }
  /** @return action */
  public String action() { return action; }
  /** @return seconds */
  public long retryAfter() { return retryAfter; }
}
