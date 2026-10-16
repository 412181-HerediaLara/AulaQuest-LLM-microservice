package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.DeferredEvaluationSummary;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;

/** Public, aggregate-only status of deferred evaluations for a course cohort.
 * @param pendingCount number of evaluations waiting for a retry
 * @param oldestPendingAt creation time of the oldest waiting evaluation
 * @param retryExhaustedCount number of evaluations that exhausted retries
 * @param hasRetryExhausted whether at least one evaluation exhausted retries
 * @param updatedAt last queue update, or summary generation time when empty */
public record DeferredEvaluationSummaryResponse(
    @JsonProperty("pending_count") long pendingCount,
    @JsonProperty("oldest_pending_at") OffsetDateTime oldestPendingAt,
    @JsonProperty("retry_exhausted_count") long retryExhaustedCount,
    @JsonProperty("has_retry_exhausted") boolean hasRetryExhausted,
    @JsonProperty("updated_at") OffsetDateTime updatedAt) {
  /** @param summary domain summary
   * @return API response without attempt IDs, learner IDs, or transcripts */
  public static DeferredEvaluationSummaryResponse from(DeferredEvaluationSummary summary) {
    return new DeferredEvaluationSummaryResponse(
        summary.pendingCount(),
        summary.oldestPendingAt(),
        summary.retryExhaustedCount(),
        summary.hasRetryExhausted(),
        summary.updatedAt());
  }
}
