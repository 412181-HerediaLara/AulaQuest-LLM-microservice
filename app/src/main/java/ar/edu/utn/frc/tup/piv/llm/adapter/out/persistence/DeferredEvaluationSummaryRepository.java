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
             coalesce(max(updated_at), now()) as updated_at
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
            rs.getObject("updated_at", OffsetDateTime.class)),
        courseCohortId);
  }
}
