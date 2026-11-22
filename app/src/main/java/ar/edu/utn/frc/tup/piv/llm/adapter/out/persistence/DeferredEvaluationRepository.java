package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Cola persistente de intentos que no se pudieron evaluar (US #369).
 * Guarda la transcripción solo mientras haga falta para reintentar: al
 * completarse o agotar los reintentos la fila la pone en {@code NULL}. */
@Repository
public class DeferredEvaluationRepository {
  /** Bounds exponential retry calculations to a safe shift width. */
  private static final int MAX_BACKOFF_EXPONENT = 16;

  /** Estado de una fila que espera su próximo reintento. */
  public static final String DEFERRED = "DEFERRED";
  /** Estado de una fila que un worker tomó y está reintentando. */
  public static final String RUNNING = "RUNNING";
  /** Estado terminal: el intento terminó evaluado. */
  public static final String COMPLETED = "COMPLETED";
  /** Estado terminal: se agotaron los reintentos ("pendiente prolongada"). */
  public static final String RETRY_EXHAUSTED = "RETRY_EXHAUSTED";

  /** Causa de retención: la key del docente no sirve y no hay respaldo. */
  public static final String HOLD_TEACHER_KEY_UNAVAILABLE = "TEACHER_KEY_UNAVAILABLE";
  /** Causa de retención: la política apagó la función. */
  public static final String HOLD_FUNCTION_OFF = "FUNCTION_OFF";
  /** Causa de retención: la función exige key de docente y el curso no la tiene. */
  public static final String HOLD_FUNCTION_REQUIRES_TEACHER_KEY = "FUNCTION_REQUIRES_TEACHER_KEY";

  /** Columnas que devuelven las lecturas de la cola. */
  private static final String COLUMNS =
      "attempt_id, course_cohort_id, learner_id, challenge_id, transcript, retry_count,"
          + " max_retries,"
          + " state, last_reason, last_attempt_at, next_retry_at, incident_id, lease_id,"
          + " organization_id";

  /** Registro de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(DeferredEvaluationRepository.class);

  /** Valores de una organización que nunca fijó los suyos (D-117). */
  private static final DeferredRetryPolicy DEFAULT_RETRY_POLICY =
      new DeferredRetryPolicy(5, Duration.ofSeconds(300), Duration.ofSeconds(14_400));

  /** Acceso JDBC a la base del servicio. */
  private final JdbcTemplate jdbc;
  /** Serializa y lee la transcripción guardada como JSONB. */
  private final ObjectMapper mapper;
  /** Organization scope captured when the attempt is enqueued. */
  private final OrganizationScopeContext organizationScope;


  /** @param jdbcParam plantilla JDBC del datasource
   * @param mapperParam mapper Jackson para la transcripción
   * @param organizationScopeParam verified organization context */
  @Autowired
  public DeferredEvaluationRepository(
      JdbcTemplate jdbcParam,
      ObjectMapper mapperParam,
      OrganizationScopeContext organizationScopeParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
    this.organizationScope = organizationScopeParam;
  }

  /** Registra un intento diferido, o lo vuelve a diferir si ya estaba.
   * Si la fila estaba cerrada, rearma el presupuesto de reintentos con el
   * límite vigente; si estaba abierta, conserva su contador y su límite.
   * @param attempt intento con su transcripción
   * @param reason motivo ciego del diferimiento
   * @param nextRetryAt momento desde el cual se puede reintentar */
  @Transactional
  public void enqueue(DeferredAttempt attempt, String reason, Instant nextRetryAt) {
    int maxRetries = currentPolicy().maxRetries();
    UUID organizationId = organizationScope.organizationForWrite();
    int rows = jdbc.update(
        """
        insert into llm.deferred_evaluations (
          attempt_id, course_cohort_id, learner_id, challenge_id, transcript, state,
          last_reason, next_retry_at, next_attempt_at, incident_id, max_retries, deferral_cause,
          organization_id
        ) values (?, ?, ?, ?, ?::jsonb, 'DEFERRED', ?, ?, ?, ?, ?, ?, ?)
        on conflict (attempt_id) do update set
          transcript = excluded.transcript,
          challenge_id = coalesce(excluded.challenge_id, deferred_evaluations.challenge_id),
          retry_count = case
            when deferred_evaluations.state in ('COMPLETED', 'RETRY_EXHAUSTED') then 0
            else deferred_evaluations.retry_count
          end,
          max_retries = case
            when deferred_evaluations.state in ('COMPLETED', 'RETRY_EXHAUSTED')
              then excluded.max_retries
            else deferred_evaluations.max_retries
          end,
          state = 'DEFERRED',
          last_reason = excluded.last_reason,
          next_retry_at = excluded.next_retry_at,
          next_attempt_at = excluded.next_attempt_at,
          lease_id = case when deferred_evaluations.state = 'RUNNING' then deferred_evaluations.lease_id else null end,
          lease_until = case when deferred_evaluations.state = 'RUNNING' then deferred_evaluations.lease_until else null end,
          deferral_cause = excluded.deferral_cause,
          ai_hold_until = null,
          incident_id = coalesce(excluded.incident_id, deferred_evaluations.incident_id),
          updated_at = now()
        where ?::uuid is null or deferred_evaluations.organization_id is null
           or deferred_evaluations.organization_id = excluded.organization_id
        """,
        attempt.attemptId(),
        attempt.courseCohortId(),
        attempt.learnerId(),
        attempt.challengeId(),
        toJson(attempt.transcript()),
        reason,
        Timestamp.from(nextRetryAt),
        Timestamp.from(nextRetryAt),
        attempt.incidentId(),
        maxRetries,
        deferralCause(reason),
        organizationId,
        organizationScope.organizationFilter());
    requireOwnedRow(rows);
    resumeWaitingReprocessing(attempt.attemptId(), organizationScope.organizationFilter());
  }

  /** Estaciona un intento que espera algo externo (la bolsa del curso): queda
   * {@code DEFERRED} pero sin próxima fecha, así que ningún claim lo toma. Si
   * lo estaba reintentando, el reintento que el claim contó no se le cobra.
   * @param attempt intento con su transcripción
   * @param reason motivo con el que espera */
  public void park(DeferredAttempt attempt, String reason) {
    int maxRetries = currentPolicy().maxRetries();
    int rows = jdbc.update(
        """
        insert into llm.deferred_evaluations (
          attempt_id, course_cohort_id, learner_id, challenge_id, transcript, state,
          last_reason, next_retry_at, incident_id, max_retries, organization_id
        ) values (?, ?, ?, ?, ?::jsonb, 'DEFERRED', ?, null, null, ?, ?)
        on conflict (attempt_id) do update set
          transcript = excluded.transcript,
          challenge_id = coalesce(excluded.challenge_id, deferred_evaluations.challenge_id),
          retry_count = case
            when deferred_evaluations.state = 'RUNNING'
              then greatest(deferred_evaluations.retry_count - 1, 0)
            when deferred_evaluations.state in ('COMPLETED', 'RETRY_EXHAUSTED') then 0
            else deferred_evaluations.retry_count
          end,
          max_retries = case
            when deferred_evaluations.state in ('COMPLETED', 'RETRY_EXHAUSTED')
              then excluded.max_retries
            else deferred_evaluations.max_retries
          end,
          state = 'DEFERRED',
          last_reason = excluded.last_reason,
          next_retry_at = null,
          next_attempt_at = null,
          lease_id = null,
          lease_until = null,
          deferral_cause = case when deferred_evaluations.ai_hold_until is not null then null
                                else deferred_evaluations.deferral_cause end,
          ai_hold_until = null,
          updated_at = now()
        where ?::uuid is null or deferred_evaluations.organization_id is null
           or deferred_evaluations.organization_id = excluded.organization_id
        """,
        attempt.attemptId(),
        attempt.courseCohortId(),
        attempt.learnerId(),
        attempt.challengeId(),
        toJson(attempt.transcript()),
        reason,
        maxRetries,
        organizationScope.organizationForWrite(),
        organizationScope.organizationFilter());
    requireOwnedRow(rows);
  }

  /** El upsert no toca una fila de otra organización:
   * en vez de seguir como si se hubiera diferido (y perder el reintento), se
   * corta con el 404 uniforme.
   * @param rows filas que insertó o actualizó el upsert */
  private static void requireOwnedRow(int rows) {
    if (rows == 0) {
      throw new OrganizationScopeContext.OrganizationScopeUnavailableException();
    }
  }

  /** @param reason motivo con el que esperan los intentos estacionados
   * @param limit máximo de cursos a devolver
   * @return cursos con intentos estacionados por ese motivo */
  public List<UUID> parkedCohorts(String reason, int limit) {
    return jdbc.queryForList(
        """
        select distinct course_cohort_id from llm.deferred_evaluations
        where state = 'DEFERRED' and next_retry_at is null and next_attempt_at is null
          and last_reason = ?
        limit ?
        """,
        UUID.class,
        reason,
        limit);
  }

  /** Página de cursos estacionados en orden de id, para recorrerlos todos.
   * @param reason motivo con el que esperan los intentos estacionados
   * @param after último curso de la página anterior, o null para empezar
   * @param limit máximo de cursos a devolver
   * @return cursos posteriores a {@code after}, en orden de id */
  public List<UUID> parkedCohortsAfter(String reason, UUID after, int limit) {
    return jdbc.queryForList(
        """
        select distinct course_cohort_id from llm.deferred_evaluations
        where state = 'DEFERRED' and next_retry_at is null and next_attempt_at is null
          and last_reason = ?
          and (cast(? as uuid) is null or course_cohort_id > cast(? as uuid))
        order by course_cohort_id
        limit ?
        """,
        UUID.class,
        reason,
        after,
        after,
        limit);
  }

  /** Devuelve a la cola los intentos estacionados de un curso: quedan
   * vencidos ahora y el claim los toma por orden de llegada.
   * @param courseCohortId curso cuya espera terminó
   * @param reason motivo con el que esperaban
   * @return intentos despertados */
  public int wakeParked(UUID courseCohortId, String reason) {
    return jdbc.update(
        """
        update llm.deferred_evaluations
        set next_retry_at = now(), next_attempt_at = now(), updated_at = now()
        where course_cohort_id = ? and state = 'DEFERRED'
          and next_retry_at is null and next_attempt_at is null and last_reason = ?
        """,
        courseCohortId,
        reason);
  }

  /** Página de intentos estacionados por un motivo, en orden de id, con lo que
   * hace falta para decidir si ya pueden seguir.
   * @param reason motivo con el que esperan
   * @param after último intento de la página anterior, o null para empezar
   * @param limit máximo de intentos
   * @return intentos posteriores a {@code after}, en orden de id */
  public List<ar.edu.utn.frc.tup.piv.llm.application.model.ParkedAttempt> parkedAttemptsAfter(
      String reason, UUID after, int limit) {
    return jdbc.query(
        """
        select attempt_id, course_cohort_id, challenge_id, organization_id, created_at
        from llm.deferred_evaluations
        where state = 'DEFERRED' and next_retry_at is null and next_attempt_at is null
          and last_reason = ?
          and (cast(? as uuid) is null or attempt_id > cast(? as uuid))
        order by attempt_id
        limit ?
        """,
        (rs, row) -> new ar.edu.utn.frc.tup.piv.llm.application.model.ParkedAttempt(
            rs.getObject("attempt_id", UUID.class),
            rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("challenge_id", UUID.class),
            rs.getObject("organization_id", UUID.class),
            rs.getObject("created_at", java.time.OffsetDateTime.class).toInstant()),
        reason,
        after,
        after,
        limit);
  }

  /** Devuelve a la cola un intento estacionado: queda vencido ahora.
   * @param attemptId intento estacionado
   * @param reason motivo con el que esperaba
   * @return si estaba estacionado y se despertó */
  public boolean wakeParkedAttempt(UUID attemptId, String reason) {
    return jdbc.update(
            """
            update llm.deferred_evaluations
            set next_retry_at = now(), next_attempt_at = now(), updated_at = now()
            where attempt_id = ? and state = 'DEFERRED'
              and next_retry_at is null and next_attempt_at is null and last_reason = ?
            """,
            attemptId,
            reason)
        == 1;
  }

  /** Cierra sin evaluar los intentos estacionados de un curso que quedó sin
   * IA y purga su transcripción (D3), como {@link #markCompleted}.
   * @param courseCohortId curso confirmado sin IA
   * @param reason motivo con el que esperaban
   * @return ids de los intentos cerrados */
  public List<UUID> completeParked(UUID courseCohortId, String reason) {
    return jdbc.queryForList(
        """
        update llm.deferred_evaluations
        set state = 'COMPLETED', transcript = null, next_retry_at = null,
            next_attempt_at = null, lease_id = null, lease_until = null,
            ai_hold_until = null, completed_at = now(), updated_at = now()
        where course_cohort_id = ? and state = 'DEFERRED'
          and next_retry_at is null and next_attempt_at is null and last_reason = ?
        returning attempt_id
        """,
        UUID.class,
        courseCohortId,
        reason);
  }

  /** Retiene un intento que la política no deja evaluar: DEFERRED sin próxima
   * fecha, con causa y plazo; como park, no cobra el reintento. Si ya estaba
   * retenido conserva su plazo original.
   * @param attempt intento con su transcripción
   * @param cause causa de la retención
   * @param holdUntil hasta cuándo espera si no lo estaba ya */
  @Transactional
  public void hold(DeferredAttempt attempt, String cause, Instant holdUntil) {
    int maxRetries = currentPolicy().maxRetries();
    int rows = jdbc.update(
        """
        insert into llm.deferred_evaluations (
          attempt_id, course_cohort_id, learner_id, challenge_id, transcript, state,
          last_reason, next_retry_at, incident_id, max_retries, deferral_cause, ai_hold_until,
          organization_id
        ) values (?, ?, ?, ?, ?::jsonb, 'DEFERRED', ?, null, null, ?, ?, ?, ?)
        on conflict (attempt_id) do update set
          transcript = excluded.transcript,
          challenge_id = coalesce(excluded.challenge_id, deferred_evaluations.challenge_id),
          retry_count = case
            when deferred_evaluations.state = 'RUNNING'
              then greatest(deferred_evaluations.retry_count - 1, 0)
            when deferred_evaluations.state in ('COMPLETED', 'RETRY_EXHAUSTED') then 0
            else deferred_evaluations.retry_count
          end,
          max_retries = case
            when deferred_evaluations.state in ('COMPLETED', 'RETRY_EXHAUSTED')
              then excluded.max_retries
            else deferred_evaluations.max_retries
          end,
          state = 'DEFERRED',
          last_reason = excluded.last_reason,
          next_retry_at = null,
          next_attempt_at = null,
          lease_id = null,
          lease_until = null,
          deferral_cause = excluded.deferral_cause,
          ai_hold_until = case
            when deferred_evaluations.state in ('COMPLETED', 'RETRY_EXHAUSTED') then excluded.ai_hold_until
            else coalesce(deferred_evaluations.ai_hold_until, excluded.ai_hold_until)
          end,
          updated_at = now()
        where ?::uuid is null or deferred_evaluations.organization_id is null
           or deferred_evaluations.organization_id = excluded.organization_id
        """,
        attempt.attemptId(),
        attempt.courseCohortId(),
        attempt.learnerId(),
        attempt.challengeId(),
        toJson(attempt.transcript()),
        cause,
        maxRetries,
        cause,
        Timestamp.from(holdUntil),
        organizationScope.organizationForWrite(),
        organizationScope.organizationFilter());
    requireOwnedRow(rows);
  }

  /** @param limit máximo de cursos a devolver
   * @return cursos con intentos retenidos por la política */
  public List<UUID> heldCohorts(int limit) {
    return jdbc.queryForList(
        """
        select distinct course_cohort_id from llm.deferred_evaluations
        where state = 'DEFERRED' and next_retry_at is null and next_attempt_at is null
          and ai_hold_until is not null
        limit ?
        """,
        UUID.class,
        limit);
  }

  /** Devuelve a la cola los intentos retenidos de un curso cuya política ya los
   * deja servir: quedan vencidos ahora y conservan su plazo hasta que se evalúen.
   * @param courseCohortId curso cuya retención terminó
   * @return intentos despertados */
  public int wakeHeld(UUID courseCohortId) {
    return jdbc.update(
        """
        update llm.deferred_evaluations
        set next_retry_at = now(), next_attempt_at = now(), updated_at = now()
        where course_cohort_id = ? and state = 'DEFERRED'
          and next_retry_at is null and next_attempt_at is null and ai_hold_until is not null
        """,
        courseCohortId);
  }

  /** Vence los intentos retenidos cuyo plazo pasó: quedan {@code RETRY_EXHAUSTED}
   * (corrección manual) y su transcripción se descarta, como al agotar los
   * reintentos. Toma las filas con {@code FOR UPDATE SKIP LOCKED}.
   * @param limit máximo de filas a vencer
   * @return las filas vencidas */
  public List<DeferredEvaluationEntry> expireHolds(int limit) {
    return jdbc.query(
        """
        with due as (
          select attempt_id
          from llm.deferred_evaluations
          where state = 'DEFERRED' and next_retry_at is null and next_attempt_at is null
            and ai_hold_until <= now()
          order by ai_hold_until
          limit ?
          for update skip locked
        )
        update llm.deferred_evaluations d
        set state = 'RETRY_EXHAUSTED', transcript = null, next_retry_at = null,
            next_attempt_at = null, lease_id = null, lease_until = null,
            ai_hold_until = null, last_failure_at = now(), updated_at = now()
        from due
        where d.attempt_id = due.attempt_id
        returning d.attempt_id, d.course_cohort_id, d.learner_id, d.challenge_id,
                  d.transcript, d.retry_count, d.max_retries, d.state, d.last_reason,
                  d.last_attempt_at, d.next_retry_at, d.incident_id, d.lease_id,
                  d.organization_id
        """,
        (rs, row) -> mapEntry(rs),
        limit);
  }

  /** Completes the pending retry after receiving the source transcript.
   * @param attemptId attempt whose source resent the transcript
   * @param organizationId organization that owns the attempt */
  private void resumeWaitingReprocessing(UUID attemptId, UUID organizationId) {
    jdbc.update(
        """
        with waiting as (
          select reprocessing_run_id, origin_incident_id, idempotency_key,
                 request_id, traceparent
            from llm.skill_incident_reprocessing_runs
           where target_attempt_id = ? and status = 'AWAITING_ORIGIN_RESEND'
           for update
        ), rearmed as (
          update llm.deferred_evaluations d
             set resume_epoch = d.resume_epoch + 1,
                 origin_incident_id = waiting.origin_incident_id,
                 updated_at = now()
            from waiting
           where d.attempt_id = ? and d.organization_id is not distinct from coalesce(?::uuid, d.organization_id) and d.state = 'DEFERRED'
             and d.transcript is not null
          returning d.attempt_id, d.resume_epoch - 1 as previous_epoch,
                    d.resume_epoch as new_epoch, waiting.reprocessing_run_id,
                    waiting.idempotency_key, waiting.request_id, waiting.traceparent
        ), audited as (
          insert into llm.deferred_evaluation_resumptions
            (attempt_id, previous_epoch, new_epoch, admin_user_id, reason,
             idempotency_key, request_id, traceparent)
          select attempt_id, previous_epoch, new_epoch, null,
                 'SKILL_INCIDENT_ORIGIN_RESEND', idempotency_key,
                 coalesce(request_id, idempotency_key), traceparent
            from rearmed
          returning attempt_id
        )
        update llm.skill_incident_reprocessing_runs r
           set status = 'PENDING'
          from rearmed
         where r.reprocessing_run_id = rearmed.reprocessing_run_id
           and exists (select 1 from audited where audited.attempt_id = rearmed.attempt_id)
        """,
        attemptId,
        attemptId,
        organizationId);
  }

  /** Lee los límites vigentes de la organización del pedido.
   * @return política aplicable a intentos diferidos */
  public DeferredRetryPolicy currentPolicy() {
    UUID organization = organizationScope.organizationFilter();
    return jdbc.query(
        """
        select max_retries, backoff_base_seconds, backoff_max_seconds
          from llm.deferred_evaluation_policies
         where organization_id = ? and evaluation_kind = 'AI_USAGE' and effective_to is null
        """,
        (rs, row) -> new DeferredRetryPolicy(
            rs.getInt("max_retries"),
            Duration.ofSeconds(rs.getLong("backoff_base_seconds")),
            Duration.ofSeconds(rs.getLong("backoff_max_seconds"))),
        organization)
        .stream().findFirst().orElseGet(() -> {
          // Rige el valor por defecto (M5).
          LOG.debug("La organización {} no fijó su política de reintentos: rige el valor por defecto", organization);
          return DEFAULT_RETRY_POLICY;
        });
  }

  /** @param limit máximo de filas a reclamar
   * @param lease duración del lease que protege cada reclamo
   * @return filas reclamadas con su lease individual */
  public List<DeferredEvaluationEntry> claimDueRetries(int limit, Duration lease) {
    return jdbc.query(
        """
        with due as (
          select attempt_id
          from llm.deferred_evaluations
          where state in ('DEFERRED', 'QUEUED', 'RETRY_WAIT')
            and coalesce(next_attempt_at, next_retry_at) <= now() and retry_count < max_retries
          order by coalesce(next_attempt_at, next_retry_at), created_at
          limit ?
          for update skip locked
        )
        update llm.deferred_evaluations d
        set state = 'RUNNING',
            retry_count = d.retry_count + 1,
            lease_id = gen_random_uuid(),
            lease_until = now() + make_interval(secs => cast(? as double precision)),
            last_attempt_at = now(),
            updated_at = now()
        from due
        where d.attempt_id = due.attempt_id
        returning d.attempt_id, d.course_cohort_id, d.learner_id, d.challenge_id,
                  d.transcript, d.retry_count, d.max_retries, d.state, d.last_reason,
                  d.last_attempt_at, d.next_retry_at, d.incident_id, d.lease_id,
                  d.organization_id
        """,
        (rs, row) -> mapEntry(rs),
        limit,
        lease.toSeconds());
  }

  /** Extiende la lease si el intento sigue perteneciendo al worker.
   * @param attemptId intento reclamado
   * @param leaseId token individual del reclamo
   * @param lease duración nueva
   * @return si el worker todavía conserva el reclamo */
  public boolean renewLease(UUID attemptId, UUID leaseId, Duration lease) {
    return jdbc.update(
        """
        update llm.deferred_evaluations
           set lease_until = now() + make_interval(secs => cast(? as double precision)),
               updated_at = now()
         where attempt_id = ? and state = 'RUNNING' and lease_id = ? and lease_until > clock_timestamp()
        """,
        lease.toSeconds(), attemptId, leaseId) == 1;
  }

  /** Reclamo inicial sobre la misma cola que recupera evaluaciones abandonadas.
   * @param attempt intento con evidencia
   * @param lease vigencia
   * @return token de la fila nueva; no toma una fila de otro worker */
  public Optional<UUID> claimInitial(DeferredAttempt attempt, Duration lease) {
    return jdbc.query("""
        insert into llm.deferred_evaluations
          (attempt_id, course_cohort_id, learner_id, challenge_id, transcript, state,
           last_reason, retry_count, max_retries, lease_id, lease_until, last_attempt_at,
           organization_id)
        values (?, ?, ?, ?, ?::jsonb, 'RUNNING', 'INITIAL_EVALUATION', 0, ?, gen_random_uuid(),
                clock_timestamp() + (? * interval '1 millisecond'), clock_timestamp(), ?)
        on conflict (attempt_id) do nothing returning lease_id
        """, (rs, row) -> rs.getObject("lease_id", UUID.class), attempt.attemptId(), attempt.courseCohortId(),
        attempt.learnerId(), attempt.challengeId(), toJson(attempt.transcript()), currentPolicy().maxRetries(), lease.toMillis(),
        organizationScope.organizationForWrite())
        .stream().findFirst();
  }

  /** Bloquea el lease en una fase corta.
   * DEFERRED permite cerrar el reintento que acaba de diferirse.
   * @param attemptId intento
   * @param leaseId propietario
   * @return si todavía pertenece al worker */
  public boolean lockLease(UUID attemptId, UUID leaseId) {
    return !jdbc.queryForList("select attempt_id from llm.deferred_evaluations"
        + " where attempt_id = ? and lease_id = ? and state in ('RUNNING', 'DEFERRED')"
        + " and lease_until > clock_timestamp() for update", UUID.class, attemptId, leaseId).isEmpty();
  }

  /** Cierra un reintento fallido: vuelve a diferir o agota la fila.
   * @param attemptId intento reintentado
   * @param reason motivo ciego, o {@code null} para conservar el registrado
   * @param nextRetryAt próximo reintento si quedan intentos
   * @return {@code true} si con este reintento se agotó el presupuesto */
  public boolean recordRetryFailure(UUID attemptId, String reason, Instant nextRetryAt) {
    return jdbc
        .query(
            """
            with changed as (
            update llm.deferred_evaluations
            set state = case when retry_count >= max_retries then 'RETRY_EXHAUSTED'
                             else 'DEFERRED' end,
                transcript = case when retry_count >= max_retries then null
                                  else transcript end,
                next_retry_at = case when retry_count >= max_retries then null
                                     else cast(? as timestamptz) end,
                next_attempt_at = case when retry_count >= max_retries then null
                                       else cast(? as timestamptz) end,
                last_reason = coalesce(cast(? as varchar), last_reason),
                last_failure_at = now(), lease_id = null, lease_until = null,
                ai_hold_until = null, updated_at = now()
            where attempt_id = ? and state in ('RUNNING', 'DEFERRED')
            returning attempt_id, resume_epoch, retry_count, state, last_reason,
                      next_attempt_at
            ), logged as (
              insert into llm.deferred_evaluation_failures
                (attempt_id, resume_epoch, attempt_number, reason_code, next_attempt_at)
              select attempt_id, resume_epoch, greatest(retry_count, 1),
                     left(coalesce(last_reason, 'RETRY_FAILED'), 64), next_attempt_at
                from changed
              on conflict (attempt_id, resume_epoch, attempt_number) do nothing
            )
            select state from changed
            """,
            (rs, row) -> RETRY_EXHAUSTED.equals(rs.getString("state")),
            Timestamp.from(nextRetryAt),
            Timestamp.from(nextRetryAt),
            reason,
            attemptId)
        .stream()
        .findFirst()
        .orElse(false);
  }

  /** Recupera las filas {@code RUNNING} que un worker no cerró (murió entre el
   * claim y el reintento): vuelven a {@code DEFERRED}, o a {@code RETRY_EXHAUSTED}
   * si ya no les quedaban reintentos.
   * @param lease tiempo máximo que una fila puede estar {@code RUNNING}
   * @return las filas recuperadas, con su estado nuevo */
  public List<DeferredEvaluationEntry> releaseStaleRunning(Duration lease) {
    return jdbc.query(
        """
        with recovered as (
        update llm.deferred_evaluations
        set state = case when retry_count >= max_retries then 'RETRY_EXHAUSTED'
                         else 'DEFERRED' end,
            transcript = case when retry_count >= max_retries then null
                              else transcript end,
            next_retry_at = case when retry_count >= max_retries then null else now() end,
            next_attempt_at = case when retry_count >= max_retries then null else now() end,
            lease_id = null,
            lease_until = null,
            updated_at = now()
        where state = 'RUNNING'
          and (lease_until <= now() or (lease_until is null and updated_at < now()
               - make_interval(secs => cast(? as double precision))))
        returning attempt_id, course_cohort_id, learner_id, challenge_id, transcript,
                  retry_count, max_retries, state, last_reason, last_attempt_at,
                  next_retry_at, incident_id, lease_id, resume_epoch, next_attempt_at,
                  organization_id
        ), logged as (
          insert into llm.deferred_evaluation_failures
            (attempt_id, resume_epoch, attempt_number, reason_code, next_attempt_at)
          select attempt_id, resume_epoch, greatest(retry_count, 1),
                 'WORKER_LEASE_EXPIRED', next_attempt_at
            from recovered
          on conflict (attempt_id, resume_epoch, attempt_number) do nothing
        )
        select attempt_id, course_cohort_id, learner_id, challenge_id, transcript,
               retry_count, max_retries, state, last_reason, last_attempt_at,
               next_retry_at, incident_id, lease_id, organization_id
          from recovered
        """,
        (rs, row) -> mapEntry(rs),
        lease.toSeconds());
  }

  /** Marca el intento como evaluado y descarta su transcripción.
   * No hace nada si el intento nunca se difirió.
   * @param attemptId intento evaluado
   * @return el incidente de la fila que se cerró, si tenía uno */
  public Optional<UUID> markCompleted(UUID attemptId) {
    return jdbc
        .query(
            """
            update llm.deferred_evaluations
            set state = 'COMPLETED', transcript = null, next_retry_at = null,
                next_attempt_at = null, lease_id = null, lease_until = null,
                ai_hold_until = null, completed_at = now(), updated_at = now()
            where attempt_id = ? and state <> 'COMPLETED'
            returning incident_id
            """,
            (rs, row) -> rs.getObject("incident_id", UUID.class),
            attemptId)
        .stream()
        .filter(Objects::nonNull)
        .findFirst();
  }

  /** @return cantidad de filas activas por estado, excluyendo COMPLETED */
  public Map<String, Long> countsByState() {
    return jdbc.query(
        """
        select state, count(*) as n
        from llm.deferred_evaluations
        where state <> 'COMPLETED'
        group by state
        """,
        rs -> {
          Map<String, Long> result = new HashMap<>();
          while (rs.next()) {
            result.put(rs.getString("state"), rs.getLong("n"));
          }
          return result;
        });
  }

  /** @param attemptId intento a buscar
   * @return cuándo se creó su fila diferida, si alguna vez se difirió */
  public Optional<Instant> createdAtOf(UUID attemptId) {
    return jdbc.query("select created_at from llm.deferred_evaluations where attempt_id = ?",
        (rs, row) -> rs.getTimestamp(1).toInstant(), attemptId).stream().findFirst();
  }

  /** @param attemptId intento a buscar
   * @return la fila del intento, si alguna vez se difirió */
  public Optional<DeferredEvaluationEntry> findByAttemptId(UUID attemptId) {
    return jdbc
        .query(
            "select " + COLUMNS + " from llm.deferred_evaluations where attempt_id = ?",
            (rs, row) -> mapEntry(rs),
            attemptId)
        .stream()
        .findFirst();
  }

  /** Cuenta las filas todavía reintentables asociadas a un incidente.
   * Las agotadas no cuentan: ya no esperan al evaluador.
   * @param incidentId incidente a consultar
   * @return filas {@code DEFERRED} o {@code RUNNING} del incidente */
  public int countOpenByIncident(UUID incidentId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from llm.deferred_evaluations
            where incident_id = ? and state in ('DEFERRED', 'RUNNING')
            """,
            Integer.class,
            incidentId);
    return count == null ? 0 : count;
  }

  private String toJson(JsonNode transcript) {
    return transcript == null ? "[]" : transcript.toString();
  }

  private String deferralCause(String reason) {
    if (reason == null) {
      return null;
    }
    return switch (reason) {
      case "CALIBRATION_UNAVAILABLE", "CALIBRATION_NOT_ASSIGNED" -> "CALIBRATION_UNAVAILABLE";
      case "EVALUATOR_UNAVAILABLE", "MODEL_UNAVAILABLE" -> "EVALUATOR_UNAVAILABLE";
      case "CALIBRATION_RECALIBRATION_REQUIRED" -> "CALIBRATION_RECALIBRATION_REQUIRED";
      case "PROFILE_SECURITY_SUSPENDED" -> "PROFILE_SECURITY_SUSPENDED";
      case HOLD_TEACHER_KEY_UNAVAILABLE, HOLD_FUNCTION_OFF, HOLD_FUNCTION_REQUIRES_TEACHER_KEY -> reason;
      default -> null;
    };
  }

  private DeferredEvaluationEntry mapEntry(ResultSet rs) throws SQLException {
    return new DeferredEvaluationEntry(
        new DeferredAttempt(
            rs.getObject("attempt_id", UUID.class),
            rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("learner_id", UUID.class),
            rs.getObject("challenge_id", UUID.class),
            readTranscript(rs.getString("transcript")),
            rs.getObject("incident_id", UUID.class)),
        rs.getInt("retry_count"),
        rs.getInt("max_retries"),
        rs.getString("state"),
        rs.getString("last_reason"),
        new RetrySchedule(
            toInstant(rs.getTimestamp("last_attempt_at")),
            toInstant(rs.getTimestamp("next_retry_at"))),
        rs.getObject("lease_id", UUID.class),
        rs.getObject("organization_id", UUID.class));
  }

  private JsonNode readTranscript(String json) {
    if (json == null) {
      return null;
    }
    try {
      return mapper.readTree(json);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Transcripción guardada ilegible", e);
    }
  }

  private static Instant toInstant(Timestamp timestamp) {
    return timestamp == null ? null : timestamp.toInstant();
  }

  /** @param attemptId intento
   * @param courseCohortId cohorte, clave de partición
   * @param learnerId alumno
   * @param challengeId desafío del intento, {@code null} si el aviso no lo traía
   * @param transcript transcripción, {@code null} si la fila ya se cerró
   * @param incidentId incidente del evaluador asociado, si lo hubo */
  public record DeferredAttempt(
      UUID attemptId,
      UUID courseCohortId,
      UUID learnerId,
      UUID challengeId,
      JsonNode transcript,
      UUID incidentId) { }

  /** @param lastAttemptAt cuándo fue el último reintento, si hubo
   * @param nextRetryAt desde cuándo se puede reintentar, si corresponde */
  public record RetrySchedule(Instant lastAttemptAt, Instant nextRetryAt) { }

  // Fila de la cola con su estado de reintento, lease y organización dueña.
  public record DeferredEvaluationEntry(
      DeferredAttempt attempt,
      int retryCount,
      int maxRetries,
      String state,
      String lastReason,
      RetrySchedule schedule,
      UUID leaseId,
      UUID organizationId) { }

  /** Política de reintentos leída desde la fila vigente en base.
   * @param maxRetries intentos máximos por época
   * @param backoffBase tiempo base de espera
   * @param backoffMaximum tope de espera */
  public record DeferredRetryPolicy(int maxRetries, Duration backoffBase, Duration backoffMaximum) {
    /** Calcula la espera exponencial acotada para el reintento indicado.
     * @param retryCount cantidad de reintentos ya realizados
     * @return demora hasta el siguiente intento, limitada por el máximo configurado */
    public Duration delayAfter(int retryCount) {
      int exponent = Math.max(0, Math.min(retryCount, MAX_BACKOFF_EXPONENT));
      Duration delay = backoffBase.multipliedBy(1L << exponent);
      return delay.compareTo(backoffMaximum) > 0 ? backoffMaximum : delay;
    }
  }
}
