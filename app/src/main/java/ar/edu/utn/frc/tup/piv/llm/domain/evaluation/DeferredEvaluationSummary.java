package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.time.OffsetDateTime;

/** Aggregate-only operational summary of deferred AI evaluations for one cohort.
 * @param pendingCount work awaiting another attempt
 * @param oldestPendingAt creation time of the oldest pending row
 * @param retryExhaustedCount work whose automatic retries are exhausted
 * @param updatedAt last update affecting this cohort's queue summary */
public record DeferredEvaluationSummary(
    long pendingCount,
    OffsetDateTime oldestPendingAt,
    long retryExhaustedCount,
    OffsetDateTime updatedAt) {
  /** @return whether at least one deferred evaluation exhausted its retries */
  public boolean hasRetryExhausted() {
    return retryExhaustedCount > 0;
  }
}
