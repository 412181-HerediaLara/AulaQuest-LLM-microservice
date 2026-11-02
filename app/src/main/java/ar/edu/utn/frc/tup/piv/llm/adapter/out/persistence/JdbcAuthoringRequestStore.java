package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringRequestStore;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.AuthoringChangeSetStatusPayload;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** JDBC store and queue for {@code authoring_requests} and
 * {@code authoring_changesets}. Candidate selection uses
 * {@code FOR UPDATE SKIP LOCKED}, and admission is serialized per cohort with a
 * transaction-scoped PostgreSQL advisory lock and a fresh active-count read.
 * No model call ever runs inside a claim transaction. */
@Repository
public class JdbcAuthoringRequestStore implements AuthoringRequestStore {
  /** Columns read by {@link #mapRequest}. */
  private static final String COLUMNS =
      """
      id, course_cohort_id, challenge_id, requested_by, idempotency_key, payload_sha256,
      base_revision, snapshot_sha256, instruction, snapshot::text as snapshot, status,
      attempt_count, next_attempt_at, claimed_at, lease_until, claim_token,
      request_id as trace_request_id, traceparent, failure_code, failure_detail_safe,
      created_at, updated_at, finished_at""";
  /** Requests table. */
  private static final String TABLE = " from llm.authoring_requests ";
  /** Select prefix. */
  private static final String SELECT = "select ";
  /** Ownership filter: cohort plus delegated teacher. */
  private static final String OWNED =
      "where course_cohort_id = ? and requested_by = ? ";
  /** Milliseconds per second for duration-to-seconds conversion. */
  private static final double MILLIS_PER_SECOND = 1000.0;
  /** Delay applied to a pending request that cannot be admitted yet. */
  private static final double ADMISSION_DEFER_SECONDS = 1.0;
  /** Maximum candidate/cohort admission attempts per call. */
  private static final int MAX_ADMISSION_TRIES = 3;
  /** Row count produced by a single-row update. */
  private static final int SINGLE_ROW = 1;
  /** Failure code used by {@link #failExhausted(int)}. */
  private static final String ATTEMPTS_EXHAUSTED = "ATTEMPTS_EXHAUSTED";
  /** Safe failure detail used by {@link #failExhausted(int)}. */
  private static final String EXHAUSTED_DETAIL =
      "The request did not finish within the allowed attempts";
  /** Stored snapshot file list type. */
  private static final TypeReference<List<StoredFile>> FILES = new TypeReference<>() { };

  /** JDBC access. */
  private final JdbcTemplate jdbc;
  /** JSON serializer and reader. */
  private final ObjectMapper mapper;
  /** Outbox producer of the terminal-status events, enqueued in the same transaction. */
  private final KafkaEventProducer events;
  /** Request row mapper. */
  private final RowMapper<AuthoringRequest> requests = (rs, n) -> mapRequest(rs);
  /** Stored request row mapper with its payload hash. */
  private final RowMapper<Saved> saved =
      (rs, n) -> new Saved(mapRequest(rs), rs.getString("payload_sha256"), false);
  /** Claim candidate row mapper. */
  private final RowMapper<Candidate> candidates =
      (rs, n) -> new Candidate(
          rs.getObject("id", UUID.class),
          rs.getObject("course_cohort_id", UUID.class),
          rs.getString("status"));

  /**
   * @param jdbcParam JDBC access
   * @param mapperParam JSON serializer
   * @param eventsParam outbox producer of the terminal-status events
   */
  public JdbcAuthoringRequestStore(
      JdbcTemplate jdbcParam, ObjectMapper mapperParam, KafkaEventProducer eventsParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
    this.events = eventsParam;
  }

  /** {@inheritDoc}. */
  @Override
  public Saved saveIfAbsent(NewRequest request) {
    List<UUID> inserted =
        jdbc.query(
            """
            insert into llm.authoring_requests (course_cohort_id, challenge_id, requested_by,
              idempotency_key, payload_sha256, base_revision, snapshot_sha256, instruction,
              snapshot, request_id, traceparent)
            values (?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, ?)
            on conflict on constraint authoring_requests_idempotency_uk do nothing
            returning id
            """,
            (rs, n) -> rs.getObject("id", UUID.class),
            request.courseCohortId(),
            request.challengeId(),
            request.requestedBy(),
            request.idempotencyKey(),
            request.payloadSha256(),
            request.baseRevision(),
            request.snapshotSha256(),
            request.instruction(),
            writeFiles(request.snapshot()),
            request.requestId(),
            request.traceparent());
    Saved stored =
        findByKey(request.courseCohortId(), request.requestedBy(), request.idempotencyKey())
            .orElseThrow(() -> new IllegalStateException("Stored authoring request not found"));
    return new Saved(stored.request(), stored.payloadSha256(), !inserted.isEmpty());
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<Saved> findByKey(UUID courseCohortId, UUID requestedBy, String idempotencyKey) {
    return jdbc
        .query(
            SELECT + COLUMNS + TABLE + OWNED + "and idempotency_key = ?",
            saved,
            courseCohortId,
            requestedBy,
            idempotencyKey)
        .stream()
        .findFirst();
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<AuthoringRequest> find(UUID courseCohortId, UUID requestedBy, UUID id) {
    return jdbc
        .query(
            SELECT + COLUMNS + TABLE + OWNED + "and id = ?",
            requests,
            courseCohortId,
            requestedBy,
            id)
        .stream()
        .findFirst();
  }

  /**
   * Claims one request after a per-cohort admission check. The advisory lock
   * serializes admission across workers and instances; the active count is read
   * again while holding it, so two concurrent claimers cannot both pass a
   * two-of-three snapshot.
   */
  @Override
  @Transactional
  public Optional<AuthoringRequest> claimNext(
      Duration lease, int maxConcurrentPerCohort, int maxAttempts) {
    Set<UUID> busyCohorts = new HashSet<>();
    for (int tryNumber = 0; tryNumber < MAX_ADMISSION_TRIES; tryNumber++) {
      Optional<Candidate> candidate =
          findCandidate(maxAttempts, maxConcurrentPerCohort, busyCohorts);
      if (candidate.isEmpty()) {
        return Optional.empty();
      }
      Candidate next = candidate.get();
      if (!tryAdvisoryLock(next.courseCohortId())) {
        busyCohorts.add(next.courseCohortId());
        deferIfPending(next);
        continue;
      }
      if (countActive(next.courseCohortId()) >= maxConcurrentPerCohort) {
        deferIfPending(next);
        return Optional.empty();
      }
      Optional<AuthoringRequest> claimed = claim(next.id(), lease, maxAttempts);
      if (claimed.isPresent()) {
        return claimed;
      }
    }
    return Optional.empty();
  }

  /** {@inheritDoc}. */
  @Override
  @Transactional
  public int failExhausted(int maxAttempts) {
    List<Terminal> failed =
        jdbc.query(
            """
            update llm.authoring_requests
            set status = 'FAILED', failure_code = ?, failure_detail_safe = ?, updated_at = now(),
                finished_at = now(), claimed_at = null, lease_until = null, claim_token = null
            where attempt_count >= ?
              and (status = 'PENDING' or (status = 'GENERATING' and lease_until <= now()))
            returning id, course_cohort_id, challenge_id
            """,
            (rs, n) -> terminal(rs),
            ATTEMPTS_EXHAUSTED,
            EXHAUSTED_DETAIL,
            maxAttempts);
    failed.forEach(
        row -> announce(row, AuthoringChangeSetStatusPayload.FAILED, ATTEMPTS_EXHAUSTED, null));
    return failed.size();
  }

  /** {@inheritDoc}. */
  @Override
  @Transactional
  public boolean markReady(UUID id, int attempt, ReadyChangeSet ready) {
    int updated =
        jdbc.update(
            """
            update llm.authoring_requests
            set status = 'READY', finished_at = now(), updated_at = now(), claimed_at = null,
                lease_until = null, claim_token = null, failure_code = null,
                failure_detail_safe = null
            where id = ? and status = 'GENERATING' and attempt_count = ?
              and lease_until > clock_timestamp()
            """,
            id,
            attempt);
    if (updated != SINGLE_ROW) {
      return false;
    }
    jdbc.update(
        """
        insert into llm.authoring_changesets
          (request_id, schema_version, content, content_sha256, model_deployment_id, provider, model)
        values (?, ?, cast(? as jsonb), ?, ?, ?, ?)
        """,
        id,
        ready.schemaVersion(),
        ready.contentJson(),
        ready.contentSha256(),
        ready.deploymentId(),
        ready.provider(),
        ready.modelId());
    announce(id, AuthoringChangeSetStatusPayload.READY, null, ready.contentSha256());
    return true;
  }

  /** {@inheritDoc}. */
  @Override
  public boolean retryLater(UUID id, int attempt, Duration delay, String code, String detail) {
    return jdbc.update(
            """
            update llm.authoring_requests
            set status = 'PENDING', updated_at = now(), claimed_at = null, lease_until = null,
                claim_token = null, failure_code = ?, failure_detail_safe = ?,
                next_attempt_at = now() + make_interval(secs => ?)
            where id = ? and status = 'GENERATING' and attempt_count = ?
              and lease_until > clock_timestamp()
            """,
            code,
            detail,
            delay.toMillis() / MILLIS_PER_SECOND,
            id,
            attempt)
        == 1;
  }

  /** {@inheritDoc}. */
  @Override
  @Transactional
  public boolean fail(UUID id, int attempt, String code, String detail) {
    boolean failed =
        jdbc.update(
                """
                update llm.authoring_requests
                set status = 'FAILED', finished_at = now(), updated_at = now(), claimed_at = null,
                    lease_until = null, claim_token = null, failure_code = ?,
                    failure_detail_safe = ?
                where id = ? and status = 'GENERATING' and attempt_count = ?
                  and lease_until > clock_timestamp()
                """,
                code,
                detail,
                id,
                attempt)
            == 1;
    if (failed) {
      announce(id, AuthoringChangeSetStatusPayload.FAILED, code, null);
    }
    return failed;
  }

  /** Enqueues the terminal-status event in the caller's transaction.
   * It never carries the ChangeSet: the consumer reads it over HTTP.
   * @param id request that reached a terminal state
   * @param status {@code READY} or {@code FAILED}
   * @param failureCode safe failure code, or {@code null}
   * @param changeSetSha256 hash of the stored ChangeSet, or {@code null} */
  private void announce(UUID id, String status, String failureCode, String changeSetSha256) {
    jdbc.query(
        """
        select id, course_cohort_id, challenge_id
        from llm.authoring_requests
        where id = ?
        """,
        (RowCallbackHandler) rs -> announce(terminal(rs), status, failureCode, changeSetSha256),
        id);
  }

  /** Same as above for a row already read, so a batch needs no lookup per request.
   * @param row identifiers of the request that reached a terminal state
   * @param status {@code READY} or {@code FAILED}
   * @param failureCode safe failure code, or {@code null}
   * @param changeSetSha256 hash of the stored ChangeSet, or {@code null} */
  private void announce(Terminal row, String status, String failureCode, String changeSetSha256) {
    var payload =
        new AuthoringChangeSetStatusPayload(
            row.id(), row.cohort(), row.challengeId(), status, failureCode, changeSetSha256);
    events.enqueueForCourse(
        KafkaTopics.LLM_EVENTS, row.id().toString(), payload.eventType(), payload, row.cohort());
  }

  private static Terminal terminal(ResultSet rs) throws SQLException {
    return new Terminal(
        rs.getObject("id", UUID.class),
        rs.getObject("course_cohort_id", UUID.class),
        rs.getObject("challenge_id", UUID.class));
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<StoredChangeSet> findChangeSet(UUID requestId) {
    return jdbc
        .query(
            """
            select content::text as content, content_sha256,
                   model_deployment_id as deployment_id, provider, model as model_id
            from llm.authoring_changesets where request_id = ?
            """,
            (rs, n) ->
                new StoredChangeSet(
                    rs.getString("content"),
                    rs.getString("content_sha256"),
                    rs.getObject("deployment_id", UUID.class),
                    rs.getString("provider"),
                    rs.getString("model_id")),
            requestId)
        .stream()
        .findFirst();
  }

  private Optional<Candidate> findCandidate(
      int maxAttempts, int maxConcurrentPerCohort, Set<UUID> excludedCohorts) {
    List<Object> args = new ArrayList<>();
    args.add(maxAttempts);
    args.add(maxConcurrentPerCohort);
    String excluded = excludedCohortsClause(excludedCohorts, args);
    return jdbc
        .query(
            """
            select c.id, c.course_cohort_id, c.status
            from llm.authoring_requests c
            where c.attempt_count < ?
              and ((c.status = 'PENDING' and c.next_attempt_at <= now())
                or (c.status = 'GENERATING' and c.lease_until <= now()))
              and (select count(*) from llm.authoring_requests g
                   where g.course_cohort_id = c.course_cohort_id
                     and g.status = 'GENERATING' and g.lease_until > now()) < ?
            """
                + excluded
                + """
            order by c.created_at
            for update skip locked
            limit 1
            """,
            candidates,
            args.toArray())
        .stream()
        .findFirst();
  }

  // Excluded cohorts prevent retrying the same locked row.
  private static String excludedCohortsClause(Set<UUID> cohorts, List<Object> args) {
    if (cohorts.isEmpty()) {
      return "";
    }
    args.addAll(cohorts);
    return "  and c.course_cohort_id not in ("
        + String.join(", ", Collections.nCopies(cohorts.size(), "?"))
        + ")\n";
  }

  private boolean tryAdvisoryLock(UUID courseCohortId) {
    Boolean locked =
        jdbc.queryForObject(
            "select pg_try_advisory_xact_lock(hashtextextended(?, 0))",
            Boolean.class,
            courseCohortId.toString());
    return Boolean.TRUE.equals(locked);
  }

  private int countActive(UUID courseCohortId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from llm.authoring_requests
            where course_cohort_id = ? and status = 'GENERATING' and lease_until > now()
            """,
            Integer.class,
            courseCohortId);
    return count == null ? 0 : count;
  }

  private Optional<AuthoringRequest> claim(UUID id, Duration lease, int maxAttempts) {
    return jdbc
        .query(
            """
            update llm.authoring_requests
            set status = 'GENERATING', attempt_count = attempt_count + 1, claimed_at = now(),
                lease_until = now() + make_interval(secs => ?), claim_token = gen_random_uuid(),
                updated_at = now(), failure_code = null, failure_detail_safe = null
            where id = ? and attempt_count < ?
            returning\s"""
                + COLUMNS,
            requests,
            lease.toMillis() / MILLIS_PER_SECOND,
            id,
            maxAttempts)
        .stream()
        .findFirst();
  }

  private void deferIfPending(Candidate candidate) {
    if (!"PENDING".equals(candidate.status())) {
      return;
    }
    jdbc.update(
        """
        update llm.authoring_requests
        set next_attempt_at = now() + make_interval(secs => ?), updated_at = now()
        where id = ? and status = 'PENDING'
        """,
        ADMISSION_DEFER_SECONDS,
        candidate.id());
  }

  private AuthoringRequest mapRequest(ResultSet rs) throws SQLException {
    String failureCode = rs.getString("failure_code");
    AuthoringFailure failure =
        failureCode == null
            ? null
            : new AuthoringFailure(failureCode, rs.getString("failure_detail_safe"));
    return new AuthoringRequest(
        rs.getObject("id", UUID.class),
        rs.getObject("course_cohort_id", UUID.class),
        rs.getObject("challenge_id", UUID.class),
        rs.getObject("requested_by", UUID.class),
        rs.getString("idempotency_key"),
        rs.getString("payload_sha256"),
        rs.getString("base_revision"),
        rs.getString("snapshot_sha256"),
        rs.getString("instruction"),
        readFiles(rs.getString("snapshot")),
        AuthoringStatus.valueOf(rs.getString("status")),
        rs.getInt("attempt_count"),
        instant(rs, "next_attempt_at"),
        instant(rs, "claimed_at"),
        instant(rs, "lease_until"),
        rs.getObject("claim_token", UUID.class),
        rs.getString("trace_request_id"),
        rs.getString("traceparent"),
        failure,
        instant(rs, "created_at"),
        instant(rs, "updated_at"),
        instant(rs, "finished_at"));
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }

  private String writeFiles(List<SnapshotFile> files) {
    try {
      return mapper.writeValueAsString(files.stream().map(StoredFile::of).toList());
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Could not serialize the authoring snapshot", exception);
    }
  }

  private List<SnapshotFile> readFiles(String json) {
    try {
      return mapper.readValue(json, FILES).stream().map(StoredFile::toFile).toList();
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Authoring snapshot is unreadable", exception);
    }
  }

  /** Snapshot file stored in the JSONB column, with snake_case keys.
   * @param path relative path
   * @param content file content
   * @param sha256 content hash */
  private record StoredFile(
      String path,
      String content,
      String sha256) {

    static StoredFile of(SnapshotFile file) {
      return new StoredFile(file.path(), file.content(), file.sha256());
    }

    SnapshotFile toFile() {
      return new SnapshotFile(path, content, sha256);
    }
  }

  /** Claim candidate selected under a row lock.
   * @param id request id
   * @param courseCohortId request cohort
   * @param status current status */
  private record Candidate(UUID id, UUID courseCohortId, String status) { }

  /** Identifiers of a request that reached a terminal state, read once for its event.
   * @param id request id
   * @param cohort request cohort
   * @param challengeId challenge the ChangeSet applies to */
  private record Terminal(UUID id, UUID cohort, UUID challengeId) { }
}
