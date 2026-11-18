package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionJobQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionObservationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialIngestionQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialRetirementQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionFailurePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionWorkerQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialIndexerQueuePort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionContent;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.sql.ResultSet;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Cola interna de ingesta de materiales LINK/VIDEO (HU 4477), sobre PostgreSQL
 * con `FOR UPDATE SKIP LOCKED` — mismo patrón que `pending_evaluations` y las
 * corridas de calibración. La Dead-Letter Queue es el estado {@code
 * DEAD_LETTER} de esta misma tabla, más la traza append-only en {@code
 * event_dead_letter} (CA2). */
@Repository
public class RagIngestionJobRepository
    implements RagIngestionJobQueryPort, RagIngestionObservationPort,
        RagMaterialIngestionQueuePort, RagMaterialRetirementQueuePort,
        RagIngestionFailurePort, RagIngestionWorkerQueuePort, RagMaterialIndexerQueuePort {
  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(RagIngestionJobRepository.class);

  /** Columnas para listados y auditoría: sin el contenido inline (puede ser de
   * hasta 100 KB), que solo necesita el worker que va a procesar el trabajo.
   */
  private static final String COLUMNS_LIGHT =
      "id, course_cohort_id, content_id, source_type, url, transcript_url, version, state,"
          + " attempts, document_id, last_error, traceparent, request_id, created_at, updated_at,"
          + " object_ref, content_hash, media_type, size_bytes, file_name, unit, topic,"
          + " source_ref, source_path, license, next_attempt_at, uploaded_by, language";

  /** Columnas de los SELECT de esta clase: las ligeras más el contenido inline. */
  private static final String COLUMNS = COLUMNS_LIGHT + ", inline_content, inline_format";

  /** Prefijo común de las consultas de lectura de trabajos. */
  private static final String SELECT_COLUMNS = "select " + COLUMNS;

  /** Prefijo SELECT de las columnas ligeras (sin contenido inline). */
  private static final String SELECT_COLUMNS_LIGHT = "select " + COLUMNS_LIGHT;

  /** Causa registrada para un trabajo que quedó {@code RUNNING} sin cerrar. */
  private static final String WORKER_INTERRUPTED = "WORKER_INTERRUPTED";

  /** Tope de trabajos devueltos por {@code GET /rag/jobs} para una cohorte. */
  private static final int MAX_JOBS_LISTED = 100;

  /** Causa registrada cuando el material se dio de baja mientras el trabajo esperaba. */
  static final String MATERIAL_REMOVED = "MATERIAL_REMOVED";

  /** Causa registrada cuando se retira todo el material del curso (#3985). */
  static final String COURSE_RETIRED = "COURSE_RETIRED";

  /** Causa registrada cuando el trabajo diferido superó la ventana de staging:
   * su copia y su URL prefirmada ya vencieron y no se puede reanudar. */
  static final String STAGING_EXPIRED = "STAGING_EXPIRED";

  /** Cuerpo estructurado del descarte para la columna `payload` de
   * `event_dead_letter` (CA2). JSONB y no texto: los consumidores del topic
   * pueden consultarlo por campo sin parsear una cadena. */
  private static final String DLQ_PAYLOAD =
      "jsonb_build_object('job_id', id::text, 'course_cohort_id', course_cohort_id::text,"
          + " 'content_id', content_id, 'version', version, 'attempts', attempts)";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Bound tenant for resource reads; queue discovery remains an internal operation. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam database access
   * @param organizationsParam trusted request or job context */
  public RagIngestionJobRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** Encola el trabajo salvo que el material ya tenga uno QUEUED, RUNNING o
   * DEFERRED_NO_AI en esa cohorte y versión (advisory lock: el NOT EXISTS solo
   * no es atómico). Un SUCCEEDED o DEAD_LETTER se reencola (republicar reindexa).
   * @param courseCohortId cohorte propietaria
   * @param source datos del material a procesar
   * @return el trabajo encolado, o vacío si ya había uno pendiente */
  @Transactional
  @Override
  public Optional<RagIngestionJob> enqueue(
      UUID courseCohortId, RagIngestionJob.Source source) {
    return enqueue(courseCohortId, source, null);
  }

  /** Encola un trabajo con contenido inline de sección.
   * @param courseCohortId cohorte propietaria
   * @param source descriptor de origen del material
   * @param section contenido inline de la sección
   * @return el trabajo encolado, o vacío si ya había uno pendiente */
  @Transactional
  @Override
  public Optional<RagIngestionJob> enqueue(
      UUID courseCohortId,
      RagIngestionJob.Source source,
      SectionContent section) {
    UUID id = UUID.randomUUID();
    // Serializa solo a los encolados del mismo material de esa cohorte, y hace
    // que
    // el NOT EXISTS vea el INSERT de la transacción concurrente; sin esto dos
    // requests simultáneos pasarían el filtro y duplicaríamos descarga y
    // embeddings.
    // execute() no acepta varargs y query() no: se ejecuta con un
    // RowCallbackHandler
    // porque el resultado se descarta.
    jdbc.query(
        "select pg_advisory_xact_lock(hashtextextended(?, 0))",
        (RowCallbackHandler) rs -> { },
        courseCohortId + ":" + source.contentId() + ":" + source.version());
    int inserted =
        jdbc.update(
            "insert into llm.rag_ingestion_jobs (id, course_cohort_id, content_id, source_type, url,"
                + " transcript_url, version, traceparent, request_id, object_ref, content_hash,"
                + " media_type, size_bytes, file_name, unit, topic, source_ref, source_path, license,"
                + " uploaded_by, inline_content, inline_format, language)"
                + " select ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ? where not exists (select 1 from"
                + " llm.rag_ingestion_jobs where course_cohort_id = ? and content_id = ?"
                + " and version = ? and state in ('QUEUED', 'RUNNING', 'DEFERRED_NO_AI'))",
            id,
            courseCohortId,
            source.contentId(),
            source.sourceType().name(),
            source.url(),
            source.transcriptUrl(),
            source.version(),
            source.correlation() == null ? null : source.correlation().traceparent(),
            source.correlation() == null ? null : source.correlation().requestId(),
            source.objectRef(),
            source.contentHash(),
            source.mediaType(),
            source.sizeBytes(),
            source.fileName(),
            source.unit(),
            source.topic(),
            source.sourceRef(),
            source.sourcePath(),
            source.license(),
            source.uploadedBy(),
            section == null ? null : section.text(),
            section == null ? null : section.format().name(),
            // Registro 2026-11-17: el idioma declarado ya no se pierde al encolar.
            source.language(),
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
            new RagIngestionJob.Progress(RagJobState.QUEUED, 0, null, null),
            section));
  }

  /** Reclama el próximo trabajo listo con {@code FOR UPDATE SKIP LOCKED}, de
   * modo que dos workers no tomen el mismo trabajo.
   * @return el trabajo reclamado y marcado {@code RUNNING}, si había alguno. */
  @Transactional
  @Override
  public Optional<RagIngestionJob> claimNextQueued() {
    // Solo el id: el contenido inline (hasta 100 KB) se lee una vez, en el RETURNING.
    List<UUID> ids =
        jdbc.queryForList(
            "select id from llm.rag_ingestion_jobs where state = 'QUEUED' and next_attempt_at <="
                + " now() order by next_attempt_at for update skip locked limit 1",
            UUID.class);
    if (ids.isEmpty()) {
      return Optional.empty();
    }
    UUID claimedId = ids.get(0);
    return jdbc.query(
        "update llm.rag_ingestion_jobs set state = 'RUNNING', updated_at = now(),"
            + " next_attempt_at = greatest(clock_timestamp(), next_attempt_at + interval '1 microsecond')"
            + " where id = ? returning " + COLUMNS,
        (rs, rowNum) -> mapRow(rs), claimedId).stream().findFirst();
  }

  /** Renueva el lease de los trabajos que esta instancia sigue procesando. Un
   * heartbeat cada minuto evita que un job largo sea reclamado como huérfano por
   * otra instancia. Solo toca jobs {@code RUNNING} de esta instancia: si la
   * instancia muere, deja de latir y la recuperación normal se encarga.
   * @param ids trabajos RUNNING reclamados por esta instancia */
  @Override
  public void touchRunning(Collection<UUID> ids) {
    if (ids == null || ids.isEmpty()) {
      return;
    }
    String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
    jdbc.update(
        "update llm.rag_ingestion_jobs set updated_at = now()"
            + " where state = 'RUNNING' and id in (" + placeholders + ")",
        ids.toArray());
  }

  /** Recupera los RUNNING huérfanos: sin intentos van a DLQ (se devuelven para
   * avisar a Tema 02 y quedan en event_dead_letter, CA2); el resto, a la cola.
   * @param staleBefore instante anterior al cual un RUNNING es huérfano
   * @param maxAttempts intentos máximos antes de descartar
   * @param retryDelay espera antes del siguiente intento de los reencolados
   * @return los trabajos descartados y los reencolados */
  @Transactional
  @Override
  public RagIngestionFailurePort.RecoveredJobs recoverStaleRunning(
      OffsetDateTime staleBefore, int maxAttempts, Duration retryDelay) {
    // Se conserva la URL: un DEAD_LETTER por WORKER_INTERRUPTED es reintentable
    // por API y el worker la necesita para reanudar. Si es una URL prefirmada
    // vencida, el reintento fallará con OBJECT_ACCESS_DENIED y Cursos deberá
    // republicar el material.
    List<RagIngestionJob> discarded =
        jdbc.query(
            "update llm.rag_ingestion_jobs set state = 'DEAD_LETTER', last_error = ?,"
                + " updated_at = now() where state = 'RUNNING' and updated_at < ?"
                + " and attempts >= ? returning " + COLUMNS,
            (rs, rowNum) -> mapRow(rs),
            WORKER_INTERRUPTED,
            staleBefore,
            maxAttempts);
    for (RagIngestionJob job : discarded) {
      logInterrupted(job, "descartado a DLQ");
      logDeadLetter(job.id(), WORKER_INTERRUPTED);
    }
    // El retraso importa: con next_attempt_at = now() el tick siguiente reclama
    // el
    // huérfano en el mismo ciclo y el backoff configurado nunca llega a
    // aplicarse.
    // Es justo el caso que más lo necesita, porque el trabajo anterior se
    // perdió
    // por un worker que murió.
    List<RagIngestionJob> requeued =
        jdbc.query(
            "update llm.rag_ingestion_jobs set state = 'QUEUED', attempts = attempts + 1,"
                + " last_error = ?, next_attempt_at = greatest(next_attempt_at + interval '1 microsecond',"
                + " clock_timestamp() + (? * interval '1 millisecond')),"
                + " updated_at = now()"
                + " where state = 'RUNNING' and updated_at < ? and attempts < ? returning "
                + COLUMNS,
            (rs, rowNum) -> mapRow(rs),
            WORKER_INTERRUPTED,
            retryDelay.toMillis(),
            staleBefore,
            maxAttempts);
    for (RagIngestionJob job : requeued) {
      logInterrupted(job, "reencolado para reintento en " + retryDelay);
    }
    return new RagIngestionFailurePort.RecoveredJobs(discarded, requeued);
  }

  /** Registra el diagnóstico completo de un trabajo interrumpido, sin URL ni
   * secretos, para poder rastrearlo por job, material y request.
   * @param job trabajo recuperado
   * @param outcome qué se hizo con el trabajo */
  private static void logInterrupted(RagIngestionJob job, String outcome) {
    LOG.warn(
        "Ingesta RAG interrumpida: {} [jobId={}, contentId={}, version={}, attempts={},"
            + " requestId={}]",
        outcome,
        job.id(),
        job.contentId(),
        job.version(),
        job.attempts(),
        job.requestId());
  }

  /** Marca un trabajo como indexado exitosamente.
   * @param id trabajo a cerrar.
   * @param documentId documento indexado.
   * @return {@code false} si el trabajo ya no estaba RUNNING (retirado o
   *     cerrado por otro proceso) */
  @Override
  public boolean markSucceeded(UUID id, UUID documentId) {
    return jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'SUCCEEDED', document_id = ?, url = null,"
            + " inline_content = null, inline_format = null, updated_at = now() where id = ? and state = 'RUNNING'",
        documentId,
        id)
        > 0;
  }

  // Transaccional para que el estado terminal y su traza en event_dead_letter
  // (CA2) no puedan divergir, aunque el UPDATE no matchee.
  /** Manda un trabajo a la Dead-Letter Queue sin más reintentos (CA4).
   * @param id trabajo a descartar.
   * @param attempts intentos consumidos hasta el fallo.
   * @param reason causa legible del descarte.
   * @return {@code false} si ya no estaba RUNNING (retirado o cerrado) */
  @Transactional
  @Override
  public boolean markDeadLetter(UUID id, int attempts, String reason) {
    int updated =
        jdbc.update(
            "update llm.rag_ingestion_jobs set state = 'DEAD_LETTER', attempts = ?,"
                + " last_error = ?, url = null, inline_content = null, inline_format = null,"
                + " updated_at = now() where id = ? and state ="
                + " 'RUNNING'",
            attempts,
            reason,
            id);
    if (updated > 0) {
      logDeadLetter(id, reason);
    }
    return updated > 0;
  }

  // En los de referencia (FILE) purga la URL prefirmada, un secreto que vence
  // en 30 min: reintentarlos exige que Cursos republique.
  /** Marca un trabajo como FAILED pero recuperable (HU #3989, tarea 3996).
   * @param id trabajo a marcar
   * @param attempts intentos consumidos hasta el fallo
   * @param reason causa legible del fallo
   * @return {@code false} si el trabajo ya no estaba RUNNING */
  @Override
  public boolean markFailed(UUID id, int attempts, String reason) {
    return jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'FAILED', attempts = ?, last_error = ?,"
            + " url = case when media_type is null then url else null end, updated_at = now()"
            + " where id = ? and state = 'RUNNING'",
        attempts,
        reason,
        id)
        > 0;
  }

  /** Reencola un FAILED reintentable o un DEAD_LETTER por WORKER_INTERRUPTED.
   * Exige una URL vigente o contenido inline: sin ninguno de ellos Cursos debe
   * republicar. El vínculo a un documento previo se limpia solo al reanudar un
   * DEAD_LETTER; un FAILED conserva el documento ya asociado.
   * @param id trabajo a reintentar
   * @return si el trabajo era reintentable y se reencoló */
  @Override
  public boolean retryFailed(UUID id) {
    return jdbc.update(
            "update llm.rag_ingestion_jobs set state = 'QUEUED', attempts = 0,"
                + " next_attempt_at = greatest(next_attempt_at + interval '1 microsecond', clock_timestamp()), last_error = null,"
                + " document_id = case when state = 'DEAD_LETTER' then null else document_id end,"
                + " updated_at = now()"
                + " where id = ? and (url is not null or inline_content is not null)"
                + " and (state = 'FAILED' or (state = 'DEAD_LETTER' and last_error = ?))",
            id,
            WORKER_INTERRUPTED)
        > 0;
  }

  /** Marca un trabajo RUNNING como diferido por ausencia de IA en la cohorte.
   * Conserva la {@code url} (no la purga, a diferencia de {@code markFailed}).
   * Establece {@code no_ai_result_reported=true}.
   * @param id identificador del trabajo
   * @return {@code true} si el trabajo estaba RUNNING y se marcó DEFERRED_NO_AI */
  @Override
  public boolean deferNoAi(UUID id) {
    return jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'DEFERRED_NO_AI',"
            + " no_ai_result_reported = true, updated_at = now()"
            + " where id = ? and state = 'RUNNING'",
        id)
        > 0;
  }

  /** Cohortes con al menos un trabajo {@code DEFERRED_NO_AI}, sin bloquear
   * filas: la consulta del modo de IA de cada cohorte va por HTTP.
   * @param afterParam última cohorte revisada; {@code null} empieza
   * @param limitParam tamaño de la página
   * @return cohortes posteriores a {@code afterParam}, en orden */
  @Override
  public List<UUID> findCohortsWithDeferredAfter(UUID afterParam, int limitParam) {
    return jdbc.queryForList(
        "select distinct course_cohort_id from llm.rag_ingestion_jobs"
            + " where state = 'DEFERRED_NO_AI'"
            + " and (cast(? as uuid) is null or course_cohort_id > cast(? as uuid))"
            + " order by course_cohort_id limit ?",
        UUID.class,
        afterParam,
        afterParam,
        limitParam);
  }

  /** Reanuda los trabajos {@code DEFERRED_NO_AI} con la copia de staging
   * vigente, pasándolos a {@code QUEUED} con {@code attempts=0} y
   * {@code next_attempt_at=now()}.
   * @param cohortId cohorte cuyos trabajos se reanudan
   * @param maxAgeHours ventana de staging en horas, desde la creación
   * @return cantidad de trabajos reanudados */
  @Override
  public int resumeDeferred(UUID cohortId, int maxAgeHours) {
    return jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'QUEUED', attempts = 0,"
            + " next_attempt_at = greatest(next_attempt_at + interval '1 microsecond', clock_timestamp()), updated_at = now()"
            + " where course_cohort_id = ? and state = 'DEFERRED_NO_AI'"
            + " and (inline_content is not null or created_at >= now() - make_interval(hours => ?))",
        cohortId,
        maxAgeHours);
  }

  /** Expira trabajos sin contenido inline y registra la traza atomicamente.
   * @param cohortId cohorte cuyos trabajos se expiran
   * @param maxAgeHours ventana de staging en horas, desde la creacion
   * @return cantidad de trabajos expirados */
  @Override
  @Transactional
  public int expireDeferred(UUID cohortId, int maxAgeHours) {
    List<UUID> candidates = jdbc.queryForList(
        "select id from llm.rag_ingestion_jobs"
            + " where course_cohort_id = ? and state = 'DEFERRED_NO_AI'"
            + " and inline_content is null and created_at < now() - make_interval(hours => ?)",
        UUID.class,
        cohortId,
        maxAgeHours);
    int expired = 0;
    for (UUID id : candidates) {
      if (markDeferredExpired(id, maxAgeHours)) {
        logDeadLetter(id, STAGING_EXPIRED);
        expired++;
      }
    }
    return expired;
  }

  private boolean markDeferredExpired(UUID id, int maxAgeHours) {
    return jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'DEAD_LETTER', last_error = ?,"
            + " url = null, inline_content = null, inline_format = null, updated_at = now()"
            + " where id = ? and state = 'DEFERRED_NO_AI'"
            + " and inline_content is null and created_at < now() - make_interval(hours => ?)",
        STAGING_EXPIRED,
        id,
        maxAgeHours)
        > 0;
  }

  /** Indica si el trabajo tiene la marca {@code no_ai_result_reported=true}.
   * @param id identificador del trabajo
   * @return {@code true} si la marca está activa; {@code false} si no existe
   *     o si la columna vale {@code false} */
  @Override
  public boolean isNoAiResultReported(UUID id) {
    List<Boolean> result = jdbc.queryForList(
        "select no_ai_result_reported from llm.rag_ingestion_jobs where id = ?",
        Boolean.class,
        id);
    return !result.isEmpty() && Boolean.TRUE.equals(result.get(0));
  }

  /** Inserta la traza append-only del descarte (CA2).
   * @param jobId trabajo descartado
   * @param reason causa legible del descarte */
  private void logDeadLetter(UUID jobId, String reason) {
    jdbc.update(
        "insert into llm.event_dead_letter (source_topic, message_key, raw_value, payload,"
            + " reason) select ?, course_cohort_id::text, " + DLQ_PAYLOAD + "::text, "
            + DLQ_PAYLOAD + ", ? from llm.rag_ingestion_jobs where id = ?",
        KafkaTopics.COURSES_EVENTS,
        reason,
        jobId);
  }

  /** Reprograma un trabajo transitorio para un nuevo intento.
   * @param id trabajo a reprogramar.
   * @param attempts intentos consumidos.
   * @param nextAttemptAt instante en que vuelve a estar listo.
   * @param reason causa del fallo, conservada para diagnóstico. */
  @Override
  public void requeue(UUID id, int attempts, OffsetDateTime nextAttemptAt, String reason) {
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'QUEUED', attempts = ?,"
            + " next_attempt_at = greatest(next_attempt_at + interval '1 microsecond', ?::timestamptz),"
            + " last_error = ?, updated_at = now() where id = ? and state = 'RUNNING'",
        attempts,
        nextAttemptAt,
        reason,
        id);
  }

  /** @param id trabajo a buscar
   * @return el trabajo, si existe */
  @Override
  public Optional<RagIngestionJob> findById(UUID id) {
    return jdbc
        .query(
            SELECT_COLUMNS + " from llm.rag_ingestion_jobs where id = ?"
                + " and organization_id is not distinct from coalesce(?::uuid, organization_id)",
            (rs, rowNum) -> mapRow(rs),
            id, organizations.optionalOrganizationFilter().orElse(null))
        .stream()
        .findFirst();
  }

  /** Observa resultados terminales sin alterar estados.
   * @param windowStart inicio de la ventana
   * @param terminalBefore límite de gracia
   * @return totales y resultados ausentes */
  @Override
  public RagIngestionObservationPort.ResultObservation observeMaterialResults(
      OffsetDateTime windowStart, OffsetDateTime terminalBefore) {
    ResultTotals totals = jdbc.queryForObject(
        "select count(*) as results, count(*) filter (where state in ('FAILED', 'DEAD_LETTER'))"
            + " as failures from llm.rag_ingestion_jobs where"
            + " (media_type is not null or source_type not in ('FILE', 'SECTION'))"
            + " and state in ('SUCCEEDED', 'FAILED', 'DEAD_LETTER')"
            + " and (last_error is null or last_error not in (?, ?, ?))"
            + " and updated_at >= ? and updated_at < ?",
        (rs, rowNum) -> new ResultTotals(rs.getLong("results"), rs.getLong("failures")),
        MATERIAL_REMOVED, COURSE_RETIRED, STAGING_EXPIRED, windowStart, terminalBefore);
    List<RagIngestionJob> missing = jdbc.query(
        SELECT_COLUMNS_LIGHT + " from llm.rag_ingestion_jobs j where"
            + " (media_type is not null or source_type not in ('FILE', 'SECTION'))"
            + " and state in ('SUCCEEDED', 'FAILED', 'DEAD_LETTER')"
            + " and (last_error is null or last_error not in (?, ?, ?))"
            + " and updated_at >= ? and updated_at < ?"
            + " and not exists (select 1 from llm.event_outbox e where e.message_key = j.content_id"
            + " and e.payload ->> 'course_cohort_id' = j.course_cohort_id::text"
            + " and e.event_type in (?, ?)"
            + " and (e.payload ->> 'version') = j.version::text)"
            + " and not exists (select 1 from llm.event_outbox newer where newer.message_key = j.content_id"
            + " and newer.payload ->> 'course_cohort_id' = j.course_cohort_id::text"
            + " and newer.event_type = ? and newer.occurred_at >= j.created_at"
            + " and (newer.payload ->> 'version')::integer > j.version)",
        (rs, rowNum) -> mapRowLight(rs),
        MATERIAL_REMOVED,
        COURSE_RETIRED,
        STAGING_EXPIRED,
        windowStart,
        terminalBefore,
        EventOutboxRepository.MATERIAL_INDEXED,
        EventOutboxRepository.MATERIAL_INDEXING_FAILED,
        EventOutboxRepository.MATERIAL_INDEXED);
    ResultTotals safeTotals = totals == null ? new ResultTotals(0, 0) : totals;
    return new RagIngestionObservationPort.ResultObservation(
        safeTotals.results(), safeTotals.failures(), missing);
  }

  /** Cuenta los trabajos accionables por estado, sin alterar la cola (auditoría
   * EP-09, T02). Alimenta el gauge {@code llm.rag.ingestion.jobs}.
   * @return cantidad de trabajos en {@code QUEUED}, {@code RUNNING} y
   *     {@code FAILED}; los estados sin filas se omiten */
  @Override
  public Map<RagJobState, Long> countJobsByState() {
    Map<RagJobState, Long> counts = new EnumMap<>(RagJobState.class);
    jdbc.query(
        "select state, count(*) as total from llm.rag_ingestion_jobs"
            + " where state in ('QUEUED', 'RUNNING', 'FAILED') group by state",
        (RowCallbackHandler)
            rs -> counts.put(RagJobState.valueOf(rs.getString("state")), rs.getLong("total")));
    return counts;
  }

  /**
   * Totales de resultados por referencia en la ventana observada.
   *
   * @param results trabajos terminales observados
   * @param failures trabajos terminales fallidos
   */
  private record ResultTotals(long results, long failures) { }

  /** Conserva evidencia de retiro sin requerir un documento o job previo.
   * @param cohort cohorte propietaria
   * @param material identificador del material
   * @param version versión declarada por el productor */
  @Override
  public void recordRetirement(UUID cohort, String material, int version) {
    jdbc.update("insert into llm.rag_material_retirements(course_cohort_id, content_id, version)"
        + " values (?, ?, ?) on conflict (course_cohort_id, content_id, version) do nothing",
        cohort, material, version);
  }

  /** Descarta los trabajos abiertos de un material dado de baja (también
   * los RUNNING: {@link #isRunning(UUID)} aborta su indexación).
   * Incluye DEFERRED_NO_AI: un material retirado no debe reanudarse.
   * @param courseCohortId cohorte propietaria
   * @param contentId material retirado
   * @return cantidad de trabajos descartados */
  @Override
  public int cancelOpenFor(UUID courseCohortId, String contentId) {
    // Un FAILED de sección conserva el texto para poder reintentarse; si el
    // material se retira, ese texto se purga para que no se reindexe.
    jdbc.update(
        "update llm.rag_ingestion_jobs set inline_content = null, inline_format = null,"
            + " updated_at = now() where course_cohort_id = ? and content_id = ?"
            + " and state = 'FAILED' and inline_content is not null",
        courseCohortId,
        contentId);
    return jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'DEAD_LETTER', last_error = ?, url = null,"
            + " inline_content = null, inline_format = null, updated_at = now() where course_cohort_id = ? and content_id = ?"
            + " and state in ('QUEUED', 'RUNNING', 'DEFERRED_NO_AI')",
        MATERIAL_REMOVED,
        courseCohortId,
        contentId);
  }

  /** Descarta todos los trabajos abiertos de la cohorte (#3985), también los
   * FAILED y DEFERRED_NO_AI: si no, un reintento volvería a indexar material de
   * un curso retirado.
   * @param courseCohortId cohorte cuyo material se retira
   * @return cantidad de trabajos descartados */
  @Override
  public int cancelOpenForCourse(UUID courseCohortId) {
    return jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'DEAD_LETTER', last_error = ?, url = null,"
            + " inline_content = null, inline_format = null, updated_at = now() where course_cohort_id = ?"
            + " and state in ('QUEUED', 'RUNNING', 'FAILED', 'DEFERRED_NO_AI')",
        COURSE_RETIRED,
        courseCohortId);
  }

  /** Lista los trabajos de ingesta asociados a una cohorte de curso (HU #4008).
   * Acotado a los más recientes para no devolver todo el histórico de la cohorte.
   * @param courseCohortId cohorte propietaria
   * @return los trabajos ordenados por fecha de creación decreciente */
  @Override
  public List<RagIngestionJob> findByCourseCohortId(UUID courseCohortId) {
    return jdbc.query(
        SELECT_COLUMNS_LIGHT
            + " from llm.rag_ingestion_jobs where course_cohort_id = ?"
            + " order by created_at desc limit " + MAX_JOBS_LISTED,
        (rs, rowNum) -> mapRowLight(rs),
        courseCohortId);
  }

  /** Confirma que el trabajo sigue {@code RUNNING} y bloquea su fila hasta el
   * commit, así la baja espera a que termine la indexación.
   *
   * @param id trabajo que el worker tiene reclamado
   * @return {@code true} si nadie lo descartó y su indexación sigue vigente */
  @Override
  public boolean isRunning(UUID id) {
    return !jdbc.queryForList(
            "select id from llm.rag_ingestion_jobs where id = ? and state = 'RUNNING' for update",
            UUID.class,
            id)
        .isEmpty();
  }

  /** @param job generación reclamada
   * @return propiedad vigente bloqueada en la transacción local */
  @Override
  public boolean lockClaim(RagIngestionJob job) {
    return !jdbc.queryForList(
        "select id from llm.rag_ingestion_jobs where id = ? and state = 'RUNNING'"
            + " and next_attempt_at = ? for update", UUID.class, job.id(), job.progress().claimGeneration()).isEmpty();
  }

  /** @param job generación reclamada
   * @return si no fue reemplazada, sin bloquear */
  @Override
  public boolean isCurrentClaim(RagIngestionJob job) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from llm.rag_ingestion_jobs where id = ? and next_attempt_at = ?)",
        Boolean.class, job.id(), job.progress().claimGeneration()));
  }

  /** {@inheritDoc}. El lock de material es el mismo que usa enqueue. */
  @Override
  public boolean lockCleanup(RagIngestionJob job) {
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", (RowCallbackHandler) rs -> { },
        job.courseCohortId() + ":" + job.contentId() + ":" + job.version());
    boolean own = !jdbc.queryForList("select id from llm.rag_ingestion_jobs where id = ?"
        + " and next_attempt_at = ? and state in ('SUCCEEDED','FAILED','DEAD_LETTER') for update",
        UUID.class, job.id(), job.progress().claimGeneration()).isEmpty();
    return own && !Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.rag_ingestion_jobs"
        + " where course_cohort_id = ? and content_id = ? and version = ? and id <> ?"
        + " and state in ('QUEUED','RUNNING','DEFERRED_NO_AI'))", Boolean.class,
        job.courseCohortId(), job.contentId(), job.version(), job.id()));
  }

  /** @param jobs generaciones de esta instancia */
  @Override
  public void touchClaims(Collection<RagIngestionJob> jobs) {
    for (RagIngestionJob job : jobs) {
      jdbc.update("update llm.rag_ingestion_jobs set updated_at = now() where id = ?"
          + " and state = 'RUNNING' and next_attempt_at = ?", job.id(), job.progress().claimGeneration());
    }
  }

  private static RagIngestionJob buildJob(ResultSet rs, SectionContent section)
      throws java.sql.SQLException {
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
                rs.getString("traceparent"), rs.getString("request_id")),
            rs.getString("object_ref"),
            rs.getString("content_hash"),
            rs.getString("media_type"),
            rs.getString("file_name"),
            rs.getObject("size_bytes", Long.class),
            rs.getString("unit"),
            rs.getString("topic"),
            rs.getString("language"),
            rs.getString("source_ref"),
            rs.getString("source_path"),
            rs.getString("license"),
            null,
            rs.getObject("uploaded_by", UUID.class)),
        new RagIngestionJob.Progress(
            RagJobState.valueOf(rs.getString("state")),
            rs.getInt("attempts"),
            rs.getObject("document_id", UUID.class),
            rs.getString("last_error"),
            rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("updated_at", OffsetDateTime.class),
            rs.getObject("next_attempt_at", OffsetDateTime.class)),
        section);
  }

  private static RagIngestionJob mapRow(ResultSet rs) throws java.sql.SQLException {
    return buildJob(rs, sectionContent(rs));
  }

  /** Igual que {@link #mapRow(java.sql.ResultSet)} pero sin leer las columnas
   * {@code inline_content} / {@code inline_format}: se usa en listados y
   * auditoría para no transferir hasta 100 KB por fila. El trabajo resultante
   * queda sin contenido de sección.
   * @param rs fila ya posicionada
   * @return el trabajo mapeado, sin contenido de sección */
  private static RagIngestionJob mapRowLight(ResultSet rs) throws java.sql.SQLException {
    return buildJob(rs, null);
  }

  /** Lee el contenido inline de sección; un formato inválido se tolera, un error de
   * lectura no (se propaga para que el trabajo se reintente).
   * @param rs fila ya posicionada
   * @return el contenido de sección, o {@code null} si no hay o es inválido
   * @throws java.sql.SQLException si falla la lectura de las columnas */
  private static SectionContent sectionContent(ResultSet rs) throws java.sql.SQLException {
    String inlineContent = rs.getString("inline_content");
    String inlineFormat = rs.getString("inline_format");
    SectionContent section = SectionContent.of(inlineContent, inlineFormat);
    if (section == null && inlineContent != null) {
      LOG.warn(
          "inline_format inválido o en blanco en el trabajo de ingesta; "
              + "se lee el trabajo sin contenido inline [format={}]",
          inlineFormat);
    }
    return section;
  }
}
