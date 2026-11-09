package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

/**
 * JDBC de {@code evaluator_authoring_jobs}: guarda los trabajos del asistente y
 * es la cola del worker. El claim es una sola sentencia con {@code FOR UPDATE
 * SKIP LOCKED}; al cerrar un trabajo se borra su entrada.
 */
@Repository
@DetailedPromptEnabled
public class JdbcAuthoringJobStore implements AuthoringJobStore {
  /** Columnas que lee {@link #map}. */
  private static final String COLUMNS = "id, course_cohort_id, requested_by, kind, status, attempts,"
      + " input::text as input, result::text as result, failure_code, request_id, traceparent, organization_id";
  /** Prefijo de las transiciones. */
  private static final String UPDATE = "update llm.evaluator_authoring_jobs set ";
  /** Condición de las transiciones: sigue corriendo y es el mismo intento. */
  private static final String WHILE_RUNNING = " where id = ? and status = 'RUNNING' and attempts = ?";
  /** Cierre común: libera la reserva y borra la entrada. */
  private static final String CLOSE = "finished_at = now(), lease_until = null, input = null";
  /** Milisegundos por segundo, para pasar una duración a segundos. */
  private static final double MILLIS_PER_SECOND = 1000.0;

  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;
  /** Organización del request que encola. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam acceso JDBC a la base propia del servicio
   * @param organizationsParam organización del request que encola */
  public JdbcAuthoringJobStore(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc}. */
  @Override
  public Enqueued enqueue(NewJob job) {
    // El trabajo del armado institucional no tiene un curso registrado: guarda
    // la organización del ADMIN que lo pidió, para que el worker la use.
    var inserted = jdbc.query("insert into llm.evaluator_authoring_jobs (organization_id, course_cohort_id, requested_by, kind,"
            + " input, idempotency_key, request_hash, request_id, traceparent) values (?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?)"
            + " on conflict on constraint evaluator_authoring_jobs_idempotency_uk do nothing returning id",
        (rs, row) -> rs.getObject("id", UUID.class),
        organizations.organizationId().orElse(null), job.owner().courseCohortId(), job.owner().requestedBy(),
        job.kind().name(), job.input(),
        job.idempotencyKey(), job.requestHash(), job.trace().requestId(), job.trace().traceparent());
    if (!inserted.isEmpty()) {
      return new Enqueued(inserted.getFirst(), true);
    }
    return jdbc.queryForObject("select id, request_hash from llm.evaluator_authoring_jobs"
            + " where course_cohort_id = ? and kind = ? and idempotency_key = ?",
        (rs, row) -> new Enqueued(rs.getObject("id", UUID.class), job.requestHash().equals(rs.getString("request_hash"))),
        job.owner().courseCohortId(), job.kind().name(), job.idempotencyKey());
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<AuthoringJob> find(UUID courseCohortId, AuthoringJobKind kind, UUID id) {
    return jdbc.query("select " + COLUMNS + " from llm.evaluator_authoring_jobs"
            + " where id = ? and course_cohort_id = ? and kind = ?",
        (rs, row) -> map(rs), id, courseCohortId, kind.name()).stream().findFirst();
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<Claimed> claimNext(Duration lease, int maxAttempts) {
    failExhausted(maxAttempts);
    return jdbc.query(UPDATE + """
            status = 'RUNNING', attempts = attempts + 1, lease_until = now() + make_interval(secs => ?)
            where id = (
              select id from llm.evaluator_authoring_jobs
              where (status = 'QUEUED' and (lease_until is null or lease_until <= now()))
                 or (status = 'RUNNING' and lease_until < now() and attempts < ?)
              order by created_at for update skip locked limit 1)
            returning\s""" + COLUMNS,
        (rs, row) -> new Claimed(map(rs), new Trace(rs.getString("request_id"), rs.getString("traceparent")),
            rs.getObject("organization_id", UUID.class)),
        seconds(lease), maxAttempts).stream().findFirst();
  }

  // Un intento vencido sin cerrarse (proceso caído) también cuenta:
  // al agotarse, el trabajo falla en vez de repetirse.
  private void failExhausted(int maxAttempts) {
    jdbc.update(UPDATE + "status = 'FAILED', failure_code = 'AUTHORING_FAILED', " + CLOSE
        + " where status = 'RUNNING' and lease_until < now() and attempts >= ?", maxAttempts);
  }

  /** {@inheritDoc}. */
  @Override
  public boolean complete(UUID id, int attempt, String result) {
    return jdbc.update(UPDATE + "status = 'COMPLETED', result = ?::jsonb, failure_code = null, " + CLOSE
        + WHILE_RUNNING, result, id, attempt) == 1;
  }

  /** {@inheritDoc}. */
  @Override
  public boolean retryLater(UUID id, int attempt, Duration delay, String code) {
    return jdbc.update(UPDATE + "status = 'QUEUED', failure_code = ?, lease_until = now() + make_interval(secs => ?)"
        + WHILE_RUNNING, code, seconds(delay), id, attempt) == 1;
  }

  /** {@inheritDoc}. */
  @Override
  public boolean fail(UUID id, int attempt, String code) {
    return jdbc.update(UPDATE + "status = 'FAILED', failure_code = ?, " + CLOSE + WHILE_RUNNING,
        code, id, attempt) == 1;
  }

  /** {@inheritDoc}. */
  @Override
  public int purgeFinishedBefore(Duration age) {
    return jdbc.update("delete from llm.evaluator_authoring_jobs"
        + " where finished_at < now() - make_interval(secs => ?)", seconds(age));
  }

  /** {@inheritDoc}. */
  @Override
  public List<FinishedJob> recentCompleted(AuthoringJob.Owner owner, AuthoringJobKind kind, int limit) {
    return jdbc.query("select " + COLUMNS + ", finished_at from llm.evaluator_authoring_jobs"
            + " where course_cohort_id = ? and requested_by = ? and kind = ? and status = 'COMPLETED'"
            + " order by finished_at desc limit ?",
        (rs, row) -> new FinishedJob(map(rs), rs.getTimestamp("finished_at").toInstant()),
        owner.courseCohortId(), owner.requestedBy(), kind.name(), limit);
  }

  /** {@inheritDoc}. */
  @Override
  public boolean existsByKey(AuthoringJob.Owner owner, AuthoringJobKind kind, UUID key) {
    return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.evaluator_authoring_jobs"
            + " where course_cohort_id = ? and requested_by = ? and kind = ? and idempotency_key = ?)",
        Boolean.class, owner.courseCohortId(), owner.requestedBy(), kind.name(), key));
  }

  /** {@inheritDoc}. */
  @Override
  public boolean hasActive(AuthoringJob.Owner owner, AuthoringJobKind kind) {
    return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.evaluator_authoring_jobs"
            + " where course_cohort_id = ? and requested_by = ? and kind = ? and status in ('QUEUED', 'RUNNING'))",
        Boolean.class, owner.courseCohortId(), owner.requestedBy(), kind.name()));
  }

  /** {@inheritDoc}. */
  @Override
  public void lockOwner(AuthoringJob.Owner owner) {
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", (RowCallbackHandler) rs -> { },
        "authoring-owner:" + owner.courseCohortId() + ":" + owner.requestedBy());
  }

  private static double seconds(Duration duration) {
    return duration.toMillis() / MILLIS_PER_SECOND;
  }

  private static AuthoringJob map(ResultSet rs) throws SQLException {
    return new AuthoringJob(
        rs.getObject("id", UUID.class),
        new AuthoringJob.Owner(rs.getObject("course_cohort_id", UUID.class), rs.getObject("requested_by", UUID.class)),
        AuthoringJobKind.valueOf(rs.getString("kind")),
        AuthoringJobStatus.valueOf(rs.getString("status")),
        rs.getInt("attempts"),
        new AuthoringJob.Payload(rs.getString("input"), rs.getString("result"), rs.getString("failure_code")));
  }
}
