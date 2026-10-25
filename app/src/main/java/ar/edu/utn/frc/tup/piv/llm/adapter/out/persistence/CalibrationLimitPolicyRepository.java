package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLimitPolicyPort;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** JDBC adapter for temporal calibration limit policy versions. */
@Repository
public class CalibrationLimitPolicyRepository implements CalibrationLimitPolicyPort {
  /** Selected columns for the effective policy query. */
  private static final String POLICY_COLUMNS = "policy_id, course_id, max_skill_count, max_skill_bytes, "
      + "max_context_tokens, max_requests_per_window, window_seconds, effective_from, effective_to";
  /** Maximum accepted length for the policy change reason. */
  private static final int MAX_REASON_LENGTH = 500;
  /** Expected number of rows updated while closing an effective policy. */
  private static final int ONE_CLOSED_POLICY = 1;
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

  /**
   * Saves a new effective policy version.
   */
  @Override
  @Transactional
  public LimitPolicy saveVersion(LimitPolicy policy, UUID changedByUserId, String reason) {
    validateWrite(policy, changedByUserId, reason);
    UUID scope = policy.courseId();
    List<UUID> current = jdbc.query("select policy_id from llm.calibration_policies"
        + " where course_id is not distinct from ? and effective_to is null for update",
        (rs, row) -> rs.getObject("policy_id", UUID.class), scope);
    java.time.Instant effectiveFrom = policy.effectiveFrom();
    if (!current.isEmpty()) {
      Timestamp oldStart = jdbc.queryForObject("select effective_from from llm.calibration_policies"
          + " where policy_id = ?", Timestamp.class, current.getFirst());
      if (oldStart != null && !effectiveFrom.isAfter(oldStart.toInstant())) {
        throw new CodedException(
            CatalogCodes.LLM_CALIBRATION_POLICY_START_INVALID,
            "New calibration policy must start after current version",
            Map.of(
                "effectiveFrom", effectiveFrom.toString(),
                "currentEffectiveFrom", oldStart.toInstant().toString()));
      }
      int closed = jdbc.update("update llm.calibration_policies set effective_to = ?"
          + " where policy_id = ? and effective_to is null", Timestamp.from(effectiveFrom), current.getFirst());
      if (closed != ONE_CLOSED_POLICY) {
        throw CatalogCodes.calibrationConflict(
            CatalogCodes.CALIBRATION_POLICY_VERSION_CONFLICT,
            Map.of("policyId", current.getFirst()));
      }
    }
    UUID id = policy.policyId();
    jdbc.update("insert into llm.calibration_policies (policy_id, course_id, max_added_dimensions,"
        + " max_subcriteria_per_dimension, reminder_lead_hours, updated_by_user_id, updated_at,"
        + " max_skill_count, max_skill_bytes, max_context_tokens, max_requests_per_window, window_seconds,"
        + " effective_from, effective_to, changed_by_user_id, reason)"
        + " values (?, ?, coalesce((select max_added_dimensions from llm.calibration_policies"
        + " where course_id is not distinct from ? order by effective_from desc limit 1), 0),"
        + " coalesce((select max_subcriteria_per_dimension from llm.calibration_policies"
        + " where course_id is not distinct from ? order by effective_from desc limit 1), 8),"
        + " coalesce((select reminder_lead_hours from llm.calibration_policies"
        + " where course_id is not distinct from ? order by effective_from desc limit 1), 72),"
        + " ?, now(), ?, ?, ?, ?, ?, ?, null, ?, ?)", id, scope, scope, scope, scope, changedByUserId,
        policy.maxSkillCount(), policy.maxSkillBytes(), policy.maxContextTokens(),
        policy.maxRequestsPerWindow(), policy.windowSeconds(), Timestamp.from(effectiveFrom), changedByUserId,
        reason.trim());
    return new LimitPolicy(id, scope, policy.limits(), effectiveFrom, null);
  }

  private static LimitPolicy mapPolicy(java.sql.ResultSet rs, int ignoredRow) throws java.sql.SQLException {
    Timestamp end = rs.getTimestamp("effective_to");
    return new LimitPolicy(rs.getObject("policy_id", UUID.class), rs.getObject("course_id", UUID.class),
        new Limits((Integer) rs.getObject("max_skill_count"), (Long) rs.getObject("max_skill_bytes"),
            (Long) rs.getObject("max_context_tokens"), (Integer) rs.getObject("max_requests_per_window"),
            (Integer) rs.getObject("window_seconds")), rs.getTimestamp("effective_from").toInstant(),
        end == null ? null : end.toInstant());
  }

  private static void validateWrite(LimitPolicy policy, UUID actor, String reason) {
    if (policy == null || policy.policyId() == null || policy.limits() == null || policy.effectiveFrom() == null
        || policy.effectiveTo() != null || actor == null || reason == null || reason.isBlank()
        || reason.length() > MAX_REASON_LENGTH) {
      throw new IllegalArgumentException("Calibration policy version is invalid");
    }
  }
}
