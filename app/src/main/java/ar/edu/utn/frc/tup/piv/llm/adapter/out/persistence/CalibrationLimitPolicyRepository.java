package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLimitPolicyPort;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC adapter for calibration limit policies. */
@Repository
public class CalibrationLimitPolicyRepository implements CalibrationLimitPolicyPort {
  /** Selected columns for the effective policy query. */
  private static final String POLICY_COLUMNS = "policy_id, course_id, max_skill_count, max_skill_bytes, "
      + "max_context_tokens, max_requests_per_window, window_seconds, effective_from, effective_to";
  /** JDBC access for policy persistence. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam database access */
  public CalibrationLimitPolicyRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /**
   * Finds the policy effective for a course and instant.
   */
  @Override
  public Optional<LimitPolicy> findEffective(UUID courseId, java.time.Instant at) {
    if (at == null) {
      throw new IllegalArgumentException("Policy evaluation instant is required");
    }
    List<LimitPolicy> result = jdbc.query("select " + POLICY_COLUMNS
        + " from llm.calibration_policies where (course_id = ? or course_id is null)"
        + " and effective_from <= ? and (effective_to is null or effective_to > ?)"
        + " order by (course_id is not null) desc, effective_from desc limit 1",
        CalibrationLimitPolicyRepository::mapPolicy, courseId, Timestamp.from(at), Timestamp.from(at));
    return result.stream().findFirst();
  }

  private static LimitPolicy mapPolicy(java.sql.ResultSet rs, int ignoredRow) throws java.sql.SQLException {
    Timestamp end = rs.getTimestamp("effective_to");
    return new LimitPolicy(rs.getObject("policy_id", UUID.class), rs.getObject("course_id", UUID.class),
        new Limits((Integer) rs.getObject("max_skill_count"), (Long) rs.getObject("max_skill_bytes"),
            (Long) rs.getObject("max_context_tokens"), (Integer) rs.getObject("max_requests_per_window"),
            (Integer) rs.getObject("window_seconds")), rs.getTimestamp("effective_from").toInstant(),
        end == null ? null : end.toInstant());
  }
}
