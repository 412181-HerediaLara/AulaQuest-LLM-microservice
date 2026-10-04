package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Cola interna de ingesta de materiales LINK/VIDEO (HU 4477), sobre PostgreSQL
 * con `FOR UPDATE SKIP LOCKED` — mismo patrón que `pending_evaluations` y las
 * corridas de calibración. La Dead-Letter Queue es el estado {@code
 * DEAD_LETTER} de esta misma tabla. */
@Repository
public class RagIngestionJobRepository {
  /** Columnas devueltas por los SELECT de esta clase. */
  private static final String COLUMNS =
      "id, course_cohort_id, content_id, source_type, url, transcript_url, version, state,"
          + " attempts, document_id, last_error, traceparent, request_id";

  /** Causa registrada para un trabajo que quedó {@code RUNNING} sin cerrar. */
  private static final String WORKER_INTERRUPTED = "WORKER_INTERRUPTED";

  /** Causa registrada cuando el material se dio de baja mientras el trabajo esperaba. */
  static final String MATERIAL_REMOVED = "MATERIAL_REMOVED";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public RagIngestionJobRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Encola el trabajo salvo que el material ya tenga uno pendiente o en curso
   * en esa cohorte y para esa versión. El {@code NOT EXISTS} no es atómico
   * entre transacciones concurrentes: se serializa con un advisory lock.
   * @param courseCohortId cohorte propietaria
   * @param source datos del material a procesar
   * @return el trabajo encolado, o vacío si ya había uno pendiente */
  @Transactional
  public Optional<RagIngestionJob> enqueue(
      UUID courseCohortId, RagIngestionJob.Source source) {
    UUID id = UUID.randomUUID();
    // Serializa solo a los encolados del mismo material de esa cohorte, y hace que
    // el NOT EXISTS vea el INSERT de la transacción concurrente; sin esto dos
    // requests simultáneos pasarían el filtro y duplicaríamos descarga y embeddings.
    // Devuelve void, así que se ejecuta con un RowCallbackHandler: leer el resultado
    // no aplica.
    jdbc.query(
        "select pg_advisory_xact_lock(hashtextextended(?, 0))",
        (RowCallbackHandler) rs -> { },
        courseCohortId + ":" + source.contentId() + ":" + source.version());
    int inserted =
        jdbc.update(
            "insert into llm.rag_ingestion_jobs (id, course_cohort_id, content_id, source_type, url,"
                + " transcript_url, version, traceparent, request_id)"
                + " select ?, ?, ?, ?, ?, ?, ?, ?, ? where not exists (select 1 from"
                + " llm.rag_ingestion_jobs where course_cohort_id = ? and content_id = ?"
                + " and version = ? and state in ('QUEUED', 'RUNNING'))",
            id,
            courseCohortId,
            source.contentId(),
            source.sourceType().name(),
            source.url(),
            source.transcriptUrl(),
            source.version(),
            source.correlation() == null ? null : source.correlation().traceparent(),
            source.correlation() == null ? null : source.correlation().requestId(),
            courseCohortId,
            source.contentId(),
            source.version());
    if (inserted == 0) {
      return Optional.empty();
    }
    return Optional.of(
        new RagIngestionJob(
            new RagIngestionJob.Identity(id, courseCohortId),
            source,
            new RagIngestionJob.Progress(RagJobState.QUEUED, 0, null, null)));
  }

  /** Reclama el próximo trabajo listo con {@code FOR UPDATE SKIP LOCKED}, de
   * modo que dos workers no tomen el mismo trabajo.
   * @return el trabajo reclamado y marcado {@code RUNNING}, si había alguno. */
  @Transactional
  public Optional<RagIngestionJob> claimNextQueued() {
    List<RagIngestionJob> rows =
        jdbc.query(
            "select "
                + COLUMNS
                + " from llm.rag_ingestion_jobs where state = 'QUEUED' and next_attempt_at <="
                + " now() order by next_attempt_at for update skip locked limit 1",
            (rs, rowNum) -> mapRow(rs));
    if (rows.isEmpty()) {
      return Optional.empty();
    }
    RagIngestionJob claimed = rows.get(0);
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'RUNNING', updated_at = now() where id = ?",
        claimed.id());
    return Optional.of(withState(claimed, RagJobState.RUNNING));
  }

  /** Recupera los RUNNING huérfanos: sin intentos van a DLQ, el resto a la cola.
   * @param staleBefore instante anterior al cual un RUNNING es huérfano
   * @param maxAttempts intentos máximos antes de descartar
   * @return cantidad de trabajos recuperados */
  @Transactional
  public int recoverStaleRunning(OffsetDateTime staleBefore, int maxAttempts) {
    int discarded =
        jdbc.update(
            "update llm.rag_ingestion_jobs set state = 'DEAD_LETTER', last_error = ?,"
                + " updated_at = now() where state = 'RUNNING' and updated_at < ? and attempts >= ?",
            WORKER_INTERRUPTED,
            staleBefore,
            maxAttempts);
    int requeued =
        jdbc.update(
            "update llm.rag_ingestion_jobs set state = 'QUEUED', attempts = attempts + 1,"
                + " last_error = ?, next_attempt_at = now(), updated_at = now()"
                + " where state = 'RUNNING' and updated_at < ? and attempts < ?",
            WORKER_INTERRUPTED,
            staleBefore,
            maxAttempts);
    return discarded + requeued;
  }

  /** Marca un trabajo como indexado exitosamente.
   * @param id trabajo a cerrar.
   * @param documentId documento indexado. */
  public void markSucceeded(UUID id, UUID documentId) {
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'SUCCEEDED', document_id = ?, updated_at ="
            + " now() where id = ? and state = 'RUNNING'",
        documentId,
        id);
  }

  /** Manda un trabajo a la Dead-Letter Queue sin más reintentos (CA4).
   * @param id trabajo a descartar.
   * @param attempts intentos consumidos hasta el fallo.
   * @param reason causa legible del descarte. */
  public void markDeadLetter(UUID id, int attempts, String reason) {
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'DEAD_LETTER', attempts = ?, last_error = ?,"
            + " updated_at = now() where id = ? and state = 'RUNNING'",
        attempts,
        reason,
        id);
  }

  /** Reprograma un trabajo transitorio para un nuevo intento.
   * @param id trabajo a reprogramar.
   * @param attempts intentos consumidos.
   * @param nextAttemptAt instante en que vuelve a estar listo.
   * @param reason causa del fallo, conservada para diagnóstico. */
  public void requeue(UUID id, int attempts, OffsetDateTime nextAttemptAt, String reason) {
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'QUEUED', attempts = ?, next_attempt_at = ?,"
            + " last_error = ?, updated_at = now() where id = ? and state = 'RUNNING'",
        attempts,
        nextAttemptAt,
        reason,
        id);
  }

  /** @param id trabajo a buscar
   * @return el trabajo, si existe */
  public Optional<RagIngestionJob> findById(UUID id) {
    return jdbc
        .query(
            "select " + COLUMNS + " from llm.rag_ingestion_jobs where id = ?",
            (rs, rowNum) -> mapRow(rs),
            id)
        .stream()
        .findFirst();
  }

  /** Descarta los trabajos abiertos de un material dado de baja (también
   * los RUNNING: {@link #isRunning(UUID)} aborta su indexación).
   * @param courseCohortId cohorte propietaria
   * @param contentId material retirado
   * @return cantidad de trabajos descartados */
  public int cancelOpenFor(UUID courseCohortId, String contentId) {
    return jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'DEAD_LETTER', last_error = ?,"
            + " updated_at = now() where course_cohort_id = ? and content_id = ?"
            + " and state in ('QUEUED', 'RUNNING')",
        MATERIAL_REMOVED,
        courseCohortId,
        contentId);
  }

  /** Confirma que el trabajo sigue {@code RUNNING} y bloquea su fila hasta el
   * commit, así la baja espera a que termine la indexación.
   *
   * @param id trabajo que el worker tiene reclamado
   * @return {@code true} si nadie lo descartó y su indexación sigue vigente */
  public boolean isRunning(UUID id) {
    return !jdbc.queryForList(
            "select id from llm.rag_ingestion_jobs where id = ? and state = 'RUNNING' for update",
            UUID.class,
            id)
        .isEmpty();
  }

  private RagIngestionJob withState(RagIngestionJob job, RagJobState state) {
    return new RagIngestionJob(
        job.identity(),
        job.source(),
        new RagIngestionJob.Progress(
            state,
            job.attempts(),
            job.documentId(),
            job.lastError()));
  }

  private static RagIngestionJob mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(
            rs.getObject("id", UUID.class), rs.getObject("course_cohort_id", UUID.class)),
        new RagIngestionJob.Source(
            rs.getString("content_id"),
            SourceType.valueOf(rs.getString("source_type")),
            rs.getString("url"),
            rs.getString("transcript_url"),
            rs.getInt("version"),
            new RagIngestionJob.Correlation(
                rs.getString("traceparent"), rs.getString("request_id"))),
        new RagIngestionJob.Progress(
            RagJobState.valueOf(rs.getString("state")),
            rs.getInt("attempts"),
            rs.getObject("document_id", UUID.class),
            rs.getString("last_error")));
  }
}
