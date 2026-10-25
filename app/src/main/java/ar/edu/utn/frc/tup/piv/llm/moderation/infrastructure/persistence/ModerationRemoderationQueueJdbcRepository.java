package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Cola de re-moderación en Postgres (EP-08, H06-01). El reclamo toma los
 * PENDING vencidos con SKIP LOCKED y corre su próximo intento un lease hacia
 * adelante, así dos workers nunca toman el mismo trabajo. */
@Repository
public class ModerationRemoderationQueueJdbcRepository implements ModerationRemoderationQueuePort {

  /** E-7 + V61: el texto vive solo mientras el trabajo espera (NOT NULL). */
  private static final String FORGET_TEXT = "candidate = '', context_json = NULL";
  /** Milisegundos por segundo, para el intervalo de Postgres. */
  private static final double MILLIS_PER_SECOND = 1000.0;
  /** Tipo JSON del contexto. */
  private static final TypeReference<List<ContextMessage>> CONTEXT_TYPE = new TypeReference<>() { };

  /** Acceso JDBC a la cola. */
  private final JdbcTemplate jdbc;
  /** Serialización del contexto. */
  private final ObjectMapper json;
  /** Default pending lifetime. */
  private static final java.time.Duration DEFAULT_TTL = java.time.Duration.ofHours(24);
  /** Same retention boundary as the expiry worker, also enforced on late results. */
  private java.time.Duration retention = DEFAULT_TTL;

  /** @param ttlParam maximum lifetime of pending work */
  @org.springframework.beans.factory.annotation.Autowired
  void setTtl(@org.springframework.beans.factory.annotation.Value("${llm.moderation.queue.ttl:PT24H}")
      java.time.Duration ttlParam) {
    retention = ttlParam;
  }

  /** @param jdbcParam acceso JDBC a la cola
   * @param jsonParam serialización del contexto */
  public ModerationRemoderationQueueJdbcRepository(JdbcTemplate jdbcParam, ObjectMapper jsonParam) {
    this.jdbc = jdbcParam;
    this.json = jsonParam;
  }

  /** No pensado para extensión.
   * @param item trabajo a encolar (idempotente por message_id)
   * @param priority 0 normal; 1 posible autolesión (MOD-H14) */
  @Override
  public void enqueue(RemoderationWorkItem item, int priority) {
    jdbc.update(
        """
        INSERT INTO llm.moderation_remoderation_queue
            (message_id, course_id, sender_id, candidate, context_json, priority, request_id, traceparent)
        VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, ?)
        ON CONFLICT (message_id) WHERE status = 'PENDING' DO NOTHING
        """,
        item.messageId(),
        item.courseId(),
        item.senderId(),
        item.candidate(),
        toJson(item.context()),
        priority,
        org.slf4j.MDC.get("requestId"),
        org.slf4j.MDC.get("traceparent"));
  }

  /** SKIP LOCKED protege solo durante la sentencia, así que el UPDATE corre el
   * intento un lease (60 s) hacia adelante; si el proceso muere, vuelve a estar
   * disponible al vencer. No pensado para extensión.
   * @param limit cantidad máxima de trabajos
   * @return los trabajos reclamados */
  @Override
  public List<RemoderationWorkItem> claimNext(int limit) {
    // ponytail: lease fijo de 60 s, muy por encima de un trabajo (2 x 300 ms).
    return jdbc.query(
        """
        UPDATE llm.moderation_remoderation_queue q
        SET next_attempt_at = now() + interval '60 seconds',
            claim_token = gen_random_uuid(), claim_generation = q.claim_generation + 1,
            attempts = q.attempts + 1,
            lease_until = now() + interval '60 seconds'
        FROM (
            SELECT id FROM llm.moderation_remoderation_queue
            WHERE status = 'PENDING' AND next_attempt_at <= now()
              AND (lease_until IS NULL OR lease_until <= now())
            ORDER BY priority DESC, enqueued_at, id
            FOR UPDATE SKIP LOCKED
            LIMIT ?
        ) due
        WHERE q.id = due.id
        RETURNING q.id, q.message_id, q.course_id, q.sender_id, q.candidate, q.context_json,
                  q.attempts, q.enqueued_at, q.claim_token, q.claim_generation, q.request_id, q.traceparent
        """,
        (rs, row) -> toItem(rs),
        limit);
  }

  /** No pensado para extensión.
   * @param item claimed work
   * @return whether ownership is still valid */
  @Override
  public boolean lockClaim(RemoderationWorkItem item) {
    return !jdbc.queryForList("""
        SELECT id FROM llm.moderation_remoderation_queue
        WHERE id = ? AND status = 'PENDING' AND claim_token = ? AND claim_generation = ?
          AND lease_until > clock_timestamp()
          AND enqueued_at >= clock_timestamp() - make_interval(secs => ?)
        FOR UPDATE
        """, Long.class, item.id(), item.claim().token(), item.claim().generation(), (double) retention.toSeconds()).isEmpty();
  }

  /** @param id row
   * @param code safe diagnosis */
  @Override
  public void recordDiagnostic(long id, String code) {
    jdbc.update("UPDATE llm.moderation_remoderation_queue SET diagnostic_code = ? WHERE id = ?", code, id);
  }

  /** No pensado para extensión.
   * @param id id del trabajo */
  @Override
  public void markDone(long id) {
    jdbc.update(
        "UPDATE llm.moderation_remoderation_queue SET status = 'DONE', " + FORGET_TEXT
            + " WHERE id = ? AND status = 'PENDING'",
        id);
  }

  /** No pensado para extensión.
   * @param id id del trabajo */
  @Override
  public void markFailed(long id) {
    jdbc.update(
        "UPDATE llm.moderation_remoderation_queue SET status = 'FAILED', " + FORGET_TEXT
            + " WHERE id = ? AND status = 'PENDING'",
        id);
  }

  /** Cuenta el intento y difiere el próximo. El tope de intentos NO vive acá:
   * lo decide el worker (llm.moderation.queue.max-attempts) y marca FAILED con
   * {@code markFailed}; y el TTL de la cola ({@code expire}) corta lo
   * que quede colgado. No pensado para extensión.
   * @param id id del trabajo
   * @param delayMillis espera antes del próximo intento, en ms */
  @Override
  public void scheduleRetry(long id, long delayMillis) {
    jdbc.update(
        """
        UPDATE llm.moderation_remoderation_queue
        SET lease_until = NULL,
            next_attempt_at = now() + make_interval(secs => ?)
        WHERE id = ? AND status = 'PENDING'
        """,
        delayMillis / MILLIS_PER_SECOND,
        id);
  }

  /** No pensado para extensión.
   * @param ttl antigüedad máxima de un trabajo pendiente
   * @return los message_id de los trabajos vencidos */
  @Override
  public List<String> findExpired(java.time.Duration ttl) {
    return jdbc.queryForList(
        "SELECT message_id FROM llm.moderation_remoderation_queue"
            + " WHERE status = 'PENDING' AND enqueued_at < now() - make_interval(secs => ?)",
        String.class,
        (double) ttl.toSeconds());
  }

  /** Hay a lo sumo un PENDING por mensaje (índice único parcial). No pensado
   * para extensión.
   * @param messageId mensaje del trabajo a vencer
   * @param ttl antigüedad máxima de un trabajo pendiente
   * @return {@code true} si lo venció */
  @Override
  public boolean expire(String messageId, java.time.Duration ttl) {
    return jdbc.update(
            "UPDATE llm.moderation_remoderation_queue SET status = 'FAILED', " + FORGET_TEXT
                + " WHERE message_id = ? AND status = 'PENDING'"
                + " AND enqueued_at < now() - make_interval(secs => ?)",
            messageId,
            (double) ttl.toSeconds())
        > 0;
  }

  /** No pensado para extensión.
   * @return cantidad de trabajos PENDING */
  @Override
  public long pendingCount() {
    Long count =
        jdbc.queryForObject(
            "SELECT count(*) FROM llm.moderation_remoderation_queue WHERE status = 'PENDING'",
            Long.class);
    return count == null ? 0 : count;
  }

  /** No pensado para extensión.
   * @param id id del trabajo
   * @return el trabajo, si existe */
  @Override
  public Optional<RemoderationWorkItem> findById(long id) {
    return jdbc
        .query(
            """
            SELECT id, message_id, course_id, sender_id, candidate, context_json, attempts, enqueued_at,
                   claim_token, claim_generation, request_id, traceparent
            FROM llm.moderation_remoderation_queue
            WHERE id = ?
            """,
            (rs, row) -> toItem(rs),
            id)
        .stream()
        .findFirst();
  }

  /** @param rs fila de la cola
   * @return el trabajo de dominio
   * @throws SQLException si falla la lectura */
  private RemoderationWorkItem toItem(ResultSet rs) throws SQLException {
    return new RemoderationWorkItem(
        rs.getLong("id"),
        rs.getString("message_id"),
        new RemoderationWorkItem.Origin(rs.getString("course_id"), rs.getString("sender_id")),
        rs.getString("candidate"),
        fromJson(rs.getString("context_json")),
        new RemoderationWorkItem.Progress(rs.getInt("attempts"),
        new RemoderationWorkItem.Claim(rs.getObject("claim_token", java.util.UUID.class),
            rs.getLong("claim_generation"), rs.getString("request_id"), rs.getString("traceparent"))));
  }

  /** @param context mensajes de contexto
   * @return JSON del contexto ([] si no hay) */
  private String toJson(List<ContextMessage> context) {
    if (context == null || context.isEmpty()) {
      return "[]";
    }
    try {
      return json.writeValueAsString(context);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException("No se pudo serializar el contexto de re-moderación", e);
    }
  }

  /** @param value JSON guardado, o null si ya se borró
   * @return mensajes de contexto */
  private List<ContextMessage> fromJson(String value) {
    if (value == null || value.isBlank()) {
      return List.of();
    }
    try {
      return json.readValue(value, CONTEXT_TYPE);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException("No se pudo deserializar el contexto de re-moderación", e);
    }
  }
}
