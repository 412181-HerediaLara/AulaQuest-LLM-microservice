package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification;
import ar.edu.utn.frc.tup.piv.llm.domain.VerificationPolicy;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

/** JDBC persistence for verification policies, windows, results and audit. */
@Component
public final class JdbcVerificationRepository implements VerificationRepository {
  /** Expected row count for guarded state transitions. */
  private static final int SINGLE_ROW = 1;
  /** Database column list used for window mapping. */
  private static final String WINDOW_COLUMNS = "verification_id, course_cohort_id, activation_id, "
      + "deployment_id, window_key, origin, requested_by_user_id, reason, state, requested_at";
  /** Row mapper for persisted verification windows. */
  private static final RowMapper<CalibrationVerification> WINDOW_MAPPER =
      JdbcVerificationRepository::mapWindow;
  /** Fixed attempt status used by the persistence mappers. */
  private static final int INVALID_ROW = -1;
  /** JDBC client for the service-owned database. */
  private final JdbcTemplate jdbc;

  /** Creates the repository.
   * @param jdbcParam JDBC client for the service database */
  public JdbcVerificationRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<VerificationPolicy> findPolicy(UUID courseCohortId) {
    return jdbc.query("SELECT course_cohort_id, enabled, interval_seconds, next_due_at, last_run_at "
        + "FROM llm.verification_policies WHERE course_cohort_id = ?", (rs, row) ->
        new VerificationPolicy(rs.getObject("course_cohort_id", UUID.class),
            rs.getBoolean("enabled"), Duration.ofSeconds(rs.getLong("interval_seconds")),
            instant(rs, "next_due_at"), instant(rs, "last_run_at")), courseCohortId)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<PolicyDetails> findPolicyDetails(UUID courseCohortId) {
    return jdbc.query("SELECT policy_id, course_cohort_id, enabled, interval_seconds, next_due_at, "
        + "last_run_at, updated_by_user_id, updated_at FROM llm.verification_policies "
        + "WHERE course_cohort_id = ?", (rs, row) -> new PolicyDetails(
            rs.getObject("policy_id", UUID.class),
            new VerificationPolicy(rs.getObject("course_cohort_id", UUID.class),
                rs.getBoolean("enabled"), Duration.ofSeconds(rs.getLong("interval_seconds")),
                instant(rs, "next_due_at"), instant(rs, "last_run_at")),
            rs.getObject("updated_by_user_id", UUID.class), instant(rs, "updated_at")),
        courseCohortId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<ActiveActivation> findActiveActivation(UUID courseCohortId) {
    return jdbc.query("SELECT a.calibration_run_id AS activation_id, r.model_deployment_id "
        + "AS deployment_id FROM llm.active_calibrations a JOIN llm.calibration_runs r "
        + "ON r.id = a.calibration_run_id WHERE a.course_id = ?", (rs, row) ->
        new ActiveActivation(rs.getObject("activation_id", UUID.class),
            rs.getObject("deployment_id", UUID.class)), courseCohortId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> findActiveCourseForActivation(UUID activationId) {
    return jdbc.query("SELECT course_id FROM llm.active_calibrations "
        + "WHERE calibration_run_id = ?", (rs, row) -> rs.getObject(1, UUID.class),
        activationId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<VerificationDetails> findVerificationDetails(UUID courseCohortId,
      UUID verificationId) {
    return jdbc.query("SELECT w.verification_id, w.course_cohort_id, w.activation_id, "
        + "w.deployment_id, w.window_key, w.origin, w.requested_by_user_id, w.reason, w.state, "
        + "w.requested_at, w.attempt_count, w.next_retry_at, w.started_at, w.finished_at, "
        + "w.last_error_code, r.calibration_run_id, r.provider_fingerprint, r.observed_provider, "
        + "r.observed_model, r.observed_model_version, r.result, r.calibration_validity, "
        + "r.evaluator_availability, r.safe_reason_code, r.observed_at "
        + "FROM llm.calibration_verification_windows w LEFT JOIN "
        + "llm.calibration_verification_results r ON r.verification_id=w.verification_id "
        + "WHERE w.course_cohort_id=? AND w.verification_id=?", (rs, row) -> {
          var window = mapWindow(rs, row);
          DeploymentSnapshot deployment = rs.getString("observed_provider") == null ? null
              : new DeploymentSnapshot(rs.getString("provider_fingerprint"),
                  rs.getString("observed_provider"), rs.getString("observed_model"),
                  rs.getString("observed_model_version"));
          ResultClassification classification = rs.getString("result") == null ? null
              : new ResultClassification(rs.getString("result"),
                  rs.getString("calibration_validity"), rs.getString("evaluator_availability"),
                  rs.getString("safe_reason_code"));
          VerificationResult result = classification == null ? null : new VerificationResult(
              rs.getObject("calibration_run_id", UUID.class), deployment, classification,
              instant(rs, "observed_at"));
          var attempt = new VerificationAttempt(rs.getInt("attempt_count"),
              instant(rs, "next_retry_at"), instant(rs, "started_at"),
              instant(rs, "finished_at"), rs.getString("last_error_code"));
          return new VerificationDetails(window, attempt, result);
        }, courseCohortId, verificationId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public VerificationPolicy savePolicy(VerificationPolicy policy) {
    UUID actor = jdbc.query("SELECT updated_by_user_id FROM llm.verification_policies "
        + "WHERE course_cohort_id=?", (rs, row) -> rs.getObject(1, UUID.class),
        policy.courseCohortId()).stream().findFirst().orElseThrow(
            () -> new IllegalArgumentException("updatedByUserId is required for a new policy"));
    return savePolicy(policy, actor);
  }

  /** {@inheritDoc} */
  @Override
  public VerificationPolicy savePolicy(VerificationPolicy policy, UUID updatedByUserId) {
    if (updatedByUserId == null) {
      throw new IllegalArgumentException("updatedByUserId is required");
    }
    jdbc.update("INSERT INTO llm.verification_policies(course_cohort_id, enabled, interval_seconds, "
        + "next_due_at, last_run_at, updated_by_user_id) VALUES (?, ?, ?, ?, ?, ?) "
        + "ON CONFLICT(course_cohort_id) DO UPDATE SET enabled=EXCLUDED.enabled, "
        + "interval_seconds=EXCLUDED.interval_seconds, next_due_at=EXCLUDED.next_due_at, "
        + "last_run_at=EXCLUDED.last_run_at, updated_at=now()", policy.courseCohortId(),
        policy.enabled(), policy.interval().toSeconds(), timestamp(policy.nextDueAt()),
        timestamp(policy.lastRunAt()),
        updatedByUserId);
    return findPolicy(policy.courseCohortId()).orElseThrow();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CalibrationVerification> findWindow(UUID activationId, String windowKey) {
    return jdbc.query("SELECT " + WINDOW_COLUMNS + " FROM llm.calibration_verification_windows "
        + "WHERE activation_id = ? AND window_key = ?", WINDOW_MAPPER, activationId, windowKey)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CalibrationVerification> findVerification(UUID verificationId) {
    return jdbc.query("SELECT " + WINDOW_COLUMNS + " FROM llm.calibration_verification_windows "
        + "WHERE verification_id = ?", WINDOW_MAPPER, verificationId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public List<CalibrationVerification> findWindows(UUID courseCohortId) {
    return jdbc.query("SELECT " + WINDOW_COLUMNS + " FROM llm.calibration_verification_windows "
        + "WHERE course_cohort_id = ? ORDER BY requested_at DESC", WINDOW_MAPPER, courseCohortId);
  }

  /** {@inheritDoc} */
  @Override
  public CalibrationVerification saveWindow(CalibrationVerification verification) {
    jdbc.update("INSERT INTO llm.calibration_verification_windows(verification_id, course_cohort_id, "
        + "activation_id, deployment_id, window_key, origin, requested_by_user_id, reason, state, "
        + "requested_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT(activation_id, window_key) "
        + "DO NOTHING", verification.verificationId(), verification.courseCohortId(),
        verification.activationId(), verification.deploymentId(), verification.windowKey(),
        verification.origin().name(), verification.requestedByUserId(), verification.reason(),
        verification.state().name(), timestamp(verification.requestedAt()));
    return findWindow(verification.activationId(), verification.windowKey()).orElseThrow();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CalibrationVerification> claimNext(String owner, Instant now, Duration lease) {
    return jdbc.query("WITH candidate AS (SELECT verification_id FROM "
        + "llm.calibration_verification_windows WHERE state='QUEUED' OR "
        + "(state='FAILED_OPERATIONAL' AND (next_retry_at IS NULL OR next_retry_at <= ?)) OR "
        + "(state='RUNNING' AND lease_until <= ?) ORDER BY requested_at FOR UPDATE SKIP LOCKED "
        + "LIMIT 1) UPDATE llm.calibration_verification_windows w SET state='RUNNING', "
        + "lease_owner=?, lease_until=?, started_at=COALESCE(started_at, ?), "
        + "attempt_count=attempt_count+1 FROM candidate c WHERE w.verification_id=c.verification_id "
        + "RETURNING " + prefixedWindowColumns(), WINDOW_MAPPER, timestamp(now), timestamp(now), owner,
        timestamp(now.plus(lease)), timestamp(now)).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public int scheduleDuePolicies(Instant now) {
    Integer scheduled = jdbc.queryForObject("WITH due AS (SELECT course_cohort_id, interval_seconds, "
        + "next_due_at FROM llm.verification_policies WHERE enabled=true AND next_due_at<=? "
        + "FOR UPDATE SKIP LOCKED), active AS (SELECT d.course_cohort_id, a.calibration_run_id "
        + "activation_id, r.model_deployment_id deployment_id, d.next_due_at FROM due d "
        + "JOIN llm.active_calibrations a ON a.course_id=d.course_cohort_id "
        + "JOIN llm.calibration_runs r ON r.id=a.calibration_run_id), inserted AS ("
        + "INSERT INTO llm.calibration_verification_windows(course_cohort_id, activation_id, "
        + "deployment_id, window_key, origin, state, requested_at) SELECT course_cohort_id, "
        + "activation_id, deployment_id, to_char(next_due_at AT TIME ZONE 'UTC', 'YYYYMMDDHH24MISS'), "
        + "'SCHEDULED', 'QUEUED', ? FROM active ON CONFLICT(activation_id, window_key) DO NOTHING "
        + "RETURNING verification_id), advanced AS (UPDATE llm.verification_policies p "
        + "SET next_due_at=GREATEST(p.next_due_at, ?) + "
        + "(p.interval_seconds * interval '1 second'), last_run_at=?, updated_at=? FROM due d "
        + "WHERE p.course_cohort_id=d.course_cohort_id RETURNING p.course_cohort_id) "
        + "SELECT count(*) FROM inserted", Integer.class, timestamp(now), timestamp(now),
        timestamp(now), timestamp(now), timestamp(now));
    if (scheduled == null) {
      throw new IllegalStateException("due policy scheduling returned no count");
    }
    return scheduled;
  }

  /** {@inheritDoc} */
  @Override
  public void complete(CalibrationVerification verification, VerificationResult result,
      Instant finishedAt, Instant retryAt, String safeErrorCode) {
    int inserted = jdbc.update("WITH completed AS (UPDATE llm.calibration_verification_windows "
        + "SET state=?, finished_at=?, next_retry_at=?, lease_owner=NULL, lease_until=NULL, "
        + "last_error_code=? WHERE verification_id=? AND state='RUNNING' RETURNING verification_id) "
        + "INSERT INTO llm.calibration_verification_results(verification_id, course_cohort_id, "
        + "activation_id, calibration_run_id, deployment_id, provider_fingerprint, observed_provider, "
        + "observed_model, observed_model_version, result, calibration_validity, "
        + "evaluator_availability, safe_reason_code, observed_at) SELECT w.verification_id, "
        + "w.course_cohort_id, w.activation_id, ?, w.deployment_id, ?, ?, ?, ?, ?, ?, ?, ?, ? "
        + "FROM llm.calibration_verification_windows w JOIN completed c "
        + "ON c.verification_id=w.verification_id ON CONFLICT (verification_id) DO UPDATE SET "
        + "course_cohort_id=EXCLUDED.course_cohort_id, activation_id=EXCLUDED.activation_id, "
        + "calibration_run_id=EXCLUDED.calibration_run_id, deployment_id=EXCLUDED.deployment_id, "
        + "provider_fingerprint=EXCLUDED.provider_fingerprint, observed_provider=EXCLUDED.observed_provider, "
        + "observed_model=EXCLUDED.observed_model, observed_model_version=EXCLUDED.observed_model_version, "
        + "result=EXCLUDED.result, calibration_validity=EXCLUDED.calibration_validity, "
        + "evaluator_availability=EXCLUDED.evaluator_availability, "
        + "safe_reason_code=EXCLUDED.safe_reason_code, observed_at=EXCLUDED.observed_at",
        verification.state().name(), timestamp(finishedAt),
        timestamp(retryAt), safeErrorCode, verification.verificationId(), result.calibrationRunId(),
        result.deployment() == null ? null : result.deployment().fingerprint(),
        result.deployment() == null ? null : result.deployment().provider(),
        result.deployment() == null ? null : result.deployment().model(),
        result.deployment() == null ? null : result.deployment().modelVersion(),
        result.classification().result(), result.classification().calibrationValidity(),
        result.classification().evaluatorAvailability(), result.classification().safeReasonCode(),
        timestamp(result.observedAt()));
    if (inserted != SINGLE_ROW) {
      throw new IllegalStateException("verification window is not leased");
    }
  }

  /** {@inheritDoc} */
  @Override
  public void auditPolicy(PolicyAudit audit) {
    jdbc.update("INSERT INTO llm.calibration_verification_audit(course_cohort_id, actor_user_id, "
        + "action, previous_state, new_state, reason, request_id, traceparent, occurred_at) "
        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", audit.courseCohortId(), audit.actorId(),
        audit.action().code(), Boolean.toString(audit.action().previousEnabled()),
        Boolean.toString(audit.action().newEnabled()), audit.action().reason(),
        audit.context().requestId(), audit.context().traceparent(), timestamp(audit.occurredAt()));
  }

  private static String prefixedWindowColumns() {
    return "w.verification_id, w.course_cohort_id, w.activation_id, w.deployment_id, w.window_key, "
        + "w.origin, w.requested_by_user_id, w.reason, w.state, w.requested_at";
  }

  private static CalibrationVerification mapWindow(ResultSet rs, int row) throws SQLException {
    if (row == INVALID_ROW) {
      throw new SQLException("invalid JDBC row number");
    }
    UUID deployment = rs.getObject("deployment_id", UUID.class);
    return new CalibrationVerification(new CalibrationVerification.Identity(
        rs.getObject("verification_id", UUID.class), rs.getObject("course_cohort_id", UUID.class),
        rs.getObject("activation_id", UUID.class), deployment, rs.getString("window_key")),
        new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.valueOf(
            rs.getString("origin")), rs.getObject("requested_by_user_id", UUID.class),
            rs.getString("reason")), CalibrationVerification.Status.valueOf(rs.getString("state")),
        rs.getTimestamp("requested_at").toInstant());
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    var value = rs.getTimestamp(column);
    return value == null ? null : value.toInstant();
  }

  private static Timestamp timestamp(Instant instant) {
    return instant == null ? null : Timestamp.from(instant);
  }
}
