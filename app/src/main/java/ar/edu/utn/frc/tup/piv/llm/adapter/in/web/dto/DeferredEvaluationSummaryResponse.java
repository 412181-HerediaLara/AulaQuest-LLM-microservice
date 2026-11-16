package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.DeferredEvaluationSummary;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.Map;

// Public, aggregate-only status of deferred evaluations for a course cohort.
// Never attempt, learner or transcript data. held_* (4.70.0): evaluations the
// organization policy holds until the teacher key is back (already inside
// pending_count), per cause, and when the first hold expires to manual
// correction (absent with nothing held).
public record DeferredEvaluationSummaryResponse(
    @JsonProperty("pending_count") long pendingCount,
    @JsonProperty("oldest_pending_at") OffsetDateTime oldestPendingAt,
    @JsonProperty("retry_exhausted_count") long retryExhaustedCount,
    @JsonProperty("has_retry_exhausted") boolean hasRetryExhausted,
    @JsonProperty("updated_at") OffsetDateTime updatedAt,
    @JsonProperty("held_count") long heldCount,
    @JsonProperty("held_by_cause") Map<String, Long> heldByCause,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("next_hold_expires_at")
    OffsetDateTime nextHoldExpiresAt) {
  /** @param summary domain summary
   * @return API response without attempt IDs, learner IDs, or transcripts */
  public static DeferredEvaluationSummaryResponse from(DeferredEvaluationSummary summary) {
    return new DeferredEvaluationSummaryResponse(
        summary.pendingCount(),
        summary.oldestPendingAt(),
        summary.retryExhaustedCount(),
        summary.hasRetryExhausted(),
        summary.updatedAt(),
        summary.held().count(),
        summary.held().byCause(),
        summary.held().earliestUntil());
  }
}
