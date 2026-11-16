package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.DeferredEvaluationSummary;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationSummaryPort;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Read-only aggregate queries for a course cohort's deferred AI evaluations. */
@Repository
public class DeferredEvaluationSummaryRepository implements DeferredEvaluationSummaryPort {
  /** Aggregate query restricted to the requested course cohort. */
  private static final String SUMMARY_SQL = """
      select count(*) filter (where state in ('DEFERRED', 'QUEUED', 'RUNNING', 'RETRY_WAIT')) as pending_count,
             min(created_at) filter (where state in ('DEFERRED', 'QUEUED', 'RUNNING', 'RETRY_WAIT')) as oldest_pending_at,
             count(*) filter (where state = 'RETRY_EXHAUSTED') as retry_exhausted_count,
             coalesce(max(updated_at), now()) as updated_at,
             count(*) filter (where state = 'DEFERRED' and next_retry_at is null and next_attempt_at is null
                              and ai_hold_until is not null) as held_count,
             count(*) filter (where state = 'DEFERRED' and next_retry_at is null and next_attempt_at is null
                              and ai_hold_until is not null and deferral_cause = 'TEACHER_KEY_UNAVAILABLE')
               as held_teacher_key_unavailable,
             count(*) filter (where state = 'DEFERRED' and next_retry_at is null and next_attempt_at is null
                              and ai_hold_until is not null and deferral_cause = 'FUNCTION_OFF') as held_function_off,
             count(*) filter (where state = 'DEFERRED' and next_retry_at is null and next_attempt_at is null
                              and ai_hold_until is not null and deferral_cause = 'FUNCTION_REQUIRES_TEACHER_KEY')
               as held_requires_teacher_key,
             min(ai_hold_until) filter (where state = 'DEFERRED' and next_retry_at is null
                                        and next_attempt_at is null) as held_earliest_until
        from llm.deferred_evaluations
       where course_cohort_id = ?
      """;

  /** JDBC access to the service-owned database. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam JDBC access to the service-owned database */
  public DeferredEvaluationSummaryRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** @param courseCohortId cohort to summarize
   * @return aggregate summary without exposing attempt identifiers or transcripts */
  @Override
  public DeferredEvaluationSummary summarize(UUID courseCohortId) {
    return jdbc.queryForObject(
        SUMMARY_SQL,
        (rs, row) -> new DeferredEvaluationSummary(
            rs.getLong("pending_count"),
            rs.getObject("oldest_pending_at", OffsetDateTime.class),
            rs.getLong("retry_exhausted_count"),
            rs.getObject("updated_at", OffsetDateTime.class),
            held(rs)),
        courseCohortId);
  }

  // Retenidos por la política, por causa; solo las causas con trabajo.
  private static DeferredEvaluationSummary.Held held(java.sql.ResultSet rs) throws java.sql.SQLException {
    var byCause = new java.util.LinkedHashMap<String, Long>();
    putIfAny(byCause, "TEACHER_KEY_UNAVAILABLE", rs.getLong("held_teacher_key_unavailable"));
    putIfAny(byCause, "FUNCTION_OFF", rs.getLong("held_function_off"));
    putIfAny(byCause, "FUNCTION_REQUIRES_TEACHER_KEY", rs.getLong("held_requires_teacher_key"));
    return new DeferredEvaluationSummary.Held(rs.getLong("held_count"), byCause,
        rs.getObject("held_earliest_until", OffsetDateTime.class));
  }

  private static void putIfAny(java.util.Map<String, Long> byCause, String cause, long count) {
    if (count > 0) {
      byCause.put(cause, count);
    }
  }
}
