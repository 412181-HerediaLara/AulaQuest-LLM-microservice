package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Cola persistente de intentos que no se pudieron evaluar (US #369).
 * Guarda la transcripción solo mientras haga falta para reintentar: al
 * completarse o agotar los reintentos la fila la pone en {@code NULL}. */
@Repository
public class DeferredEvaluationRepository {

  /** Estado de una fila que espera su próximo reintento. */
  public static final String DEFERRED = "DEFERRED";
  /** Estado de una fila que un worker tomó y está reintentando. */
  public static final String RUNNING = "RUNNING";
  /** Estado terminal: el intento terminó evaluado. */
  public static final String COMPLETED = "COMPLETED";
  /** Estado terminal: se agotaron los reintentos ("pendiente prolongada"). */
  public static final String RETRY_EXHAUSTED = "RETRY_EXHAUSTED";

  /** Columnas que devuelven las lecturas de la cola. */
  private static final String COLUMNS =
      "attempt_id, course_cohort_id, learner_id, challenge_id, transcript, retry_count,"
          + " max_retries,"
          + " state, last_reason, last_attempt_at, next_retry_at, incident_id";

  /** Acceso JDBC a la base del servicio. */
  private final JdbcTemplate jdbc;
  /** Serializa y lee la transcripción guardada como JSONB. */
  private final ObjectMapper mapper;
  /** Reintentos que recibe cada fila al encolarse o al rearmarse. */
  private final int maxRetries;

  /** @param jdbcParam plantilla JDBC del datasource
   * @param mapperParam mapper Jackson para la transcripción
   * @param maxRetriesParam límite de reintentos por intento (US #5002)
   * @throws IllegalArgumentException si el límite no es positivo */
  public DeferredEvaluationRepository(
      JdbcTemplate jdbcParam,
      ObjectMapper mapperParam,
      @Value("${llm.evaluation.deferred-retry.max-retries:5}") int maxRetriesParam) {
    if (maxRetriesParam <= 0) {
      throw new IllegalArgumentException(
          "El límite de reintentos de evaluación debe ser mayor que cero"
              + " (llm.evaluation.deferred-retry.max-retries=" + maxRetriesParam + ")");
    }
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
    this.maxRetries = maxRetriesParam;
  }

  /** Registra un intento diferido, o lo vuelve a diferir si ya estaba.
   * Si la fila estaba cerrada, rearma el presupuesto de reintentos con el
   * límite vigente; si estaba abierta, conserva su contador y su límite.
   * @param attempt intento con su transcripción
   * @param reason motivo ciego del diferimiento
   * @param nextRetryAt momento desde el cual se puede reintentar */
  public void enqueue(DeferredAttempt attempt, String reason, Instant nextRetryAt) {
    jdbc.update(
        """
        insert into llm.deferred_evaluations (
          attempt_id, course_cohort_id, learner_id, challenge_id, transcript, state,
          last_reason, next_retry_at, incident_id, max_retries
        ) values (?, ?, ?, ?, ?::jsonb, 'DEFERRED', ?, ?, ?, ?)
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
          incident_id = coalesce(excluded.incident_id, deferred_evaluations.incident_id),
          updated_at = now()
        """,
        attempt.attemptId(),
        attempt.courseCohortId(),
        attempt.learnerId(),
        attempt.challengeId(),
        toJson(attempt.transcript()),
        reason,
        Timestamp.from(nextRetryAt),
        attempt.incidentId(),
        maxRetries);
  }

  /** Estaciona un intento que espera algo externo (la bolsa del curso): queda
   * {@code DEFERRED} pero sin próxima fecha, así que ningún claim lo toma. Si
   * lo estaba reintentando, el reintento que el claim contó no se le cobra.
   * @param attempt intento con su transcripción
   * @param reason motivo con el que espera */
  public void park(DeferredAttempt attempt, String reason) {
    jdbc.update(
        """
        insert into llm.deferred_evaluations (
          attempt_id, course_cohort_id, learner_id, challenge_id, transcript, state,
          last_reason, next_retry_at, incident_id, max_retries
        ) values (?, ?, ?, ?, ?::jsonb, 'DEFERRED', ?, null, null, ?)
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
          updated_at = now()
        """,
        attempt.attemptId(),
        attempt.courseCohortId(),
        attempt.learnerId(),
        attempt.challengeId(),
        toJson(attempt.transcript()),
        reason,
        maxRetries);
  }

  /** @param reason motivo con el que esperan los intentos estacionados
   * @param limit máximo de cursos a devolver
   * @return cursos con intentos estacionados por ese motivo */
  public List<UUID> parkedCohorts(String reason, int limit) {
    return jdbc.queryForList(
        """
        select distinct course_cohort_id from llm.deferred_evaluations
        where state = 'DEFERRED' and next_retry_at is null and last_reason = ?
        limit ?
        """,
        UUID.class,
        reason,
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
        set next_retry_at = now(), updated_at = now()
        where course_cohort_id = ? and state = 'DEFERRED'
          and next_retry_at is null and last_reason = ?
        """,
        courseCohortId,
        reason);
  }

  /** Toma hasta {@code limit} filas vencidas y las pasa a {@code RUNNING}.
   * {@code SKIP LOCKED} evita que dos workers tomen la misma fila; el mismo
   * {@code UPDATE} cuenta el reintento y fija {@code last_attempt_at}.
   * @param limit máximo de filas a tomar
   * @return las filas tomadas, ya con el reintento contado */
  public List<DeferredEvaluationEntry> claimDueRetries(int limit) {
    return jdbc.query(
        """
        with due as (
          select attempt_id
          from llm.deferred_evaluations
          where state = 'DEFERRED' and next_retry_at <= now() and retry_count < max_retries
          order by next_retry_at, created_at
          limit ?
          for update skip locked
        )
        update llm.deferred_evaluations d
        set state = 'RUNNING',
            retry_count = d.retry_count + 1,
            last_attempt_at = now(),
            updated_at = now()
        from due
        where d.attempt_id = due.attempt_id
        returning d.attempt_id, d.course_cohort_id, d.learner_id, d.challenge_id,
                  d.transcript, d.retry_count, d.max_retries, d.state, d.last_reason,
                  d.last_attempt_at, d.next_retry_at, d.incident_id
        """,
        (rs, row) -> mapEntry(rs),
        limit);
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
            update llm.deferred_evaluations
            set state = case when retry_count >= max_retries then 'RETRY_EXHAUSTED'
                             else 'DEFERRED' end,
                transcript = case when retry_count >= max_retries then null
                                  else transcript end,
                next_retry_at = case when retry_count >= max_retries then null
                                     else cast(? as timestamptz) end,
                last_reason = coalesce(cast(? as varchar), last_reason),
                updated_at = now()
            where attempt_id = ? and state in ('RUNNING', 'DEFERRED')
            returning state
            """,
            (rs, row) -> RETRY_EXHAUSTED.equals(rs.getString("state")),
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
        update llm.deferred_evaluations
        set state = case when retry_count >= max_retries then 'RETRY_EXHAUSTED'
                         else 'DEFERRED' end,
            transcript = case when retry_count >= max_retries then null
                              else transcript end,
            next_retry_at = case when retry_count >= max_retries then null else now() end,
            updated_at = now()
        where state = 'RUNNING' and updated_at < now() - make_interval(secs => cast(? as double precision))
        returning attempt_id, course_cohort_id, learner_id, challenge_id, transcript,
                  retry_count, max_retries, state, last_reason, last_attempt_at,
                  next_retry_at, incident_id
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
            set state = 'COMPLETED', transcript = null, next_retry_at = null, updated_at = now()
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
            toInstant(rs.getTimestamp("next_retry_at"))));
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

  /** @param attempt intento diferido
   * @param retryCount reintentos ya hechos
   * @param maxRetries límite de reintentos
   * @param state estado actual
   * @param lastReason último motivo de falla
   * @param schedule último reintento y próximo reintento posible */
  public record DeferredEvaluationEntry(
      DeferredAttempt attempt,
      int retryCount,
      int maxRetries,
      String state,
      String lastReason,
      RetrySchedule schedule) { }
}
