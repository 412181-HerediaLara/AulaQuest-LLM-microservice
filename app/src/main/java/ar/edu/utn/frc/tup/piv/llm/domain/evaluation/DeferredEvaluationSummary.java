package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.time.OffsetDateTime;
import java.util.Map;

/** Aggregate-only operational summary of deferred AI evaluations for one cohort.
 * @param pendingCount work awaiting another attempt (includes the held work)
 * @param oldestPendingAt creation time of the oldest pending row
 * @param retryExhaustedCount work whose automatic retries are exhausted
 * @param updatedAt last update affecting this cohort's queue summary
 * @param held work the organization policy holds until its key is back */
public record DeferredEvaluationSummary(
    long pendingCount,
    OffsetDateTime oldestPendingAt,
    long retryExhaustedCount,
    OffsetDateTime updatedAt,
    Held held) {
  /** Summary without policy-held work.
   * @param pendingCountParam work awaiting another attempt
   * @param oldestPendingAtParam creation time of the oldest pending row
   * @param retryExhaustedCountParam work whose automatic retries are exhausted
   * @param updatedAtParam last update affecting this cohort's queue summary */
  public DeferredEvaluationSummary(
      long pendingCountParam, OffsetDateTime oldestPendingAtParam, long retryExhaustedCountParam,
      OffsetDateTime updatedAtParam) {
    this(pendingCountParam, oldestPendingAtParam, retryExhaustedCountParam, updatedAtParam, Held.NONE);
  }

  /** @return whether at least one deferred evaluation exhausted its retries */
  public boolean hasRetryExhausted() {
    return retryExhaustedCount > 0;
  }

  /** Work held by the organization policy until {@code ai_hold_until}.
   * @param count held evaluations
   * @param byCause held evaluations per cause, only causes with work
   * @param earliestUntil soonest {@code ai_hold_until}, or null */
  public record Held(long count, Map<String, Long> byCause, OffsetDateTime earliestUntil) {
    /** Nothing held. */
    public static final Held NONE = new Held(0, Map.of(), null);

    /** Keeps the cause counts immutable. */
    public Held {
      byCause = Map.copyOf(byCause);
    }
  }
}
