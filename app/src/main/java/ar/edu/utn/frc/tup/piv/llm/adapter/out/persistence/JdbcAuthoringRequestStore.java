package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringRequestStore;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** JDBC de {@code authoring_requests} y {@code authoring_changesets}. El claim
 * es una sola sentencia con {@code FOR UPDATE SKIP LOCKED}; el límite por
 * cohorte se evalúa dentro del mismo statement, antes de mover a GENERATING. */
@Repository
public class JdbcAuthoringRequestStore implements AuthoringRequestStore {
  /** Columnas leídas por {@link #mapRequest}. */
  private static final String COLUMNS =
      """
      id, course_cohort_id, challenge_id, requested_by, idempotency_key, payload_sha256,
      base_revision, snapshot_sha256, instruction, snapshot::text as snapshot, status,
      attempt_count, next_attempt_at, claimed_at, lease_until, claim_token,
      request_id as trace_request_id, traceparent, failure_code, failure_detail_safe,
      created_at, updated_at, finished_at""";
  /** Tabla de pedidos. */
  private static final String TABLE = " from llm.authoring_requests ";
  /** Prefijo de los select. */
  private static final String SELECT = "select ";
  /** Filtro de propiedad del pedido. */
  private static final String OWNED =
      "where course_cohort_id = ? and requested_by = ? ";
  /** Milisegundos por segundo para pasar una duración a segundos. */
  private static final double MILLIS_PER_SECOND = 1000.0;
  /** Tipo de la lista de archivos guardada. */
  private static final TypeReference<List<StoredFile>> FILES = new TypeReference<>() { };

  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;
  /** Serializa y lee las columnas JSON. */
  private final ObjectMapper mapper;
  /** Mapea una fila a un pedido. */
  private final RowMapper<AuthoringRequest> requests = (rs, n) -> mapRequest(rs);
  /** Mapea una fila a un pedido con su huella. */
  private final RowMapper<Saved> saved =
      (rs, n) -> new Saved(mapRequest(rs), rs.getString("payload_sha256"), false);

  /**
   * @param jdbcParam acceso JDBC
   * @param mapperParam serializador JSON
   */
  public JdbcAuthoringRequestStore(JdbcTemplate jdbcParam, ObjectMapper mapperParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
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
            .orElseThrow(() -> new IllegalStateException("El pedido de autoría no se encontró"));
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

  /** {@inheritDoc}. */
  @Override
  public Optional<AuthoringRequest> claimNext(Duration lease, int maxConcurrentPerCohort) {
    return jdbc
        .query(
            """
            update llm.authoring_requests r
            set status = 'GENERATING', attempt_count = attempt_count + 1,
                claimed_at = now(), lease_until = now() + make_interval(secs => ?),
                claim_token = gen_random_uuid(), updated_at = now(),
                failure_code = null, failure_detail_safe = null
            where r.id = (
              select c.id from llm.authoring_requests c
              where ((c.status = 'PENDING' and c.next_attempt_at <= now())
                  or (c.status = 'GENERATING' and c.lease_until <= now()))
                and (select count(*) from llm.authoring_requests g
                     where g.course_cohort_id = c.course_cohort_id
                       and g.status = 'GENERATING' and g.lease_until > now())
                    < ?
              order by c.created_at
              for update skip locked
              limit 1)
            returning\s"""
                + COLUMNS,
            requests,
            lease.toMillis() / MILLIS_PER_SECOND,
            maxConcurrentPerCohort)
        .stream()
        .findFirst();
  }

  /** {@inheritDoc}. */
  @Override
  @Transactional
  public boolean markReady(
      UUID id,
      int attempt,
      AuthoringChangeSet changeSet,
      String contentJson,
      String contentSha256,
      UUID deploymentId,
      String provider,
      String modelId) {
    int updated =
        jdbc.update(
            """
            update llm.authoring_requests
            set status = 'READY', finished_at = now(), updated_at = now(), claimed_at = null,
                lease_until = null, claim_token = null, failure_code = null,
                failure_detail_safe = null
            where id = ? and status = 'GENERATING' and attempt_count = ?
            """,
            id,
            attempt);
    if (updated != 1) {
      return false;
    }
    jdbc.update(
        """
        insert into llm.authoring_changesets
          (request_id, schema_version, content, content_sha256, model_deployment_id, provider, model)
        values (?, ?, cast(? as jsonb), ?, ?, ?, ?)
        """,
        id,
        changeSet.schemaVersion(),
        contentJson,
        contentSha256,
        deploymentId,
        provider,
        modelId);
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
  public boolean fail(UUID id, int attempt, String code, String detail) {
    return jdbc.update(
            """
            update llm.authoring_requests
            set status = 'FAILED', finished_at = now(), updated_at = now(), claimed_at = null,
                lease_until = null, claim_token = null, failure_code = ?,
                failure_detail_safe = ?
            where id = ? and status = 'GENERATING' and attempt_count = ?
            """,
            code,
            detail,
            id,
            attempt)
        == 1;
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
      throw new IllegalStateException("No se pudo serializar el snapshot de autoría", exception);
    }
  }

  private List<SnapshotFile> readFiles(String json) {
    try {
      return mapper.readValue(json, FILES).stream().map(StoredFile::toFile).toList();
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Snapshot de autoría ilegible", exception);
    }
  }

  /** Archivo del snapshot en la columna JSONB, con claves snake_case. */
  private record StoredFile(
      String path,
      String content,
      @JsonProperty("sha256") String sha256) {

    static StoredFile of(SnapshotFile file) {
      return new StoredFile(file.path(), file.content(), file.sha256());
    }

    SnapshotFile toFile() {
      return new SnapshotFile(path, content, sha256);
    }
  }
}
