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

  /** @param jdbcParam acceso JDBC a la cola
   * @param jsonParam serialización del contexto */
  public ModerationRemoderationQueueJdbcRepository(JdbcTemplate jdbcParam, ObjectMapper jsonParam) {
    this.jdbc = jdbcParam;
    this.json = jsonParam;
  }

  /** No pensado para extensión.
   * @param item trabajo a encolar (idempotente por message_id) */
  @Override
  public void enqueue(RemoderationWorkItem item) {
    jdbc.update(
        """
        INSERT INTO llm.moderation_remoderation_queue
            (message_id, course_id, sender_id, candidate, context_json)
        VALUES (?, ?, ?, ?, ?::jsonb)
        ON CONFLICT (message_id) WHERE status = 'PENDING' DO NOTHING
        """,
        item.messageId(),
        item.courseId(),
        item.senderId(),
        item.candidate(),
        toJson(item.context()));
  }

  /** SKIP LOCKED + lease de 60 s: si el proceso muere, el trabajo vuelve al
   * vencer. El intento se cuenta acá, al reclamar, así un trabajo que mata al
   * proceso igual suma. No pensado para extensión.
   * @param limit cantidad máxima de trabajos
   * @return los trabajos reclamados */
  @Override
  public List<RemoderationWorkItem> claimNext(int limit) {
    // ponytail: lease fijo de 60 s, muy por encima de un trabajo (2 x 300 ms).
    return jdbc.query(
        """
        UPDATE llm.moderation_remoderation_queue q
        SET next_attempt_at = now() + interval '60 seconds', attempts = q.attempts + 1
        FROM (
            SELECT id FROM llm.moderation_remoderation_queue
            WHERE status = 'PENDING' AND next_attempt_at <= now()
            ORDER BY enqueued_at
            FOR UPDATE SKIP LOCKED
            LIMIT ?
        ) due
        WHERE q.id = due.id
        RETURNING q.id, q.message_id, q.course_id, q.sender_id, q.candidate, q.context_json,
                  q.attempts, q.enqueued_at
        """,
        (rs, row) -> toItem(rs),
        limit);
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

  /** Difiere el próximo intento (ya contado al reclamar). El tope lo decide
   * el worker; solo actúa sobre PENDING. No pensado para extensión.
   * @param id id del trabajo
   * @param delayMillis espera antes del próximo intento, en ms */
  @Override
  public void scheduleRetry(long id, long delayMillis) {
    jdbc.update(
        """
        UPDATE llm.moderation_remoderation_queue
        SET next_attempt_at = now() + make_interval(secs => ?)
        WHERE id = ? AND status = 'PENDING'
        """,
        delayMillis / MILLIS_PER_SECOND,
        id);
  }

  /** PENDING más viejos que el TTL y sin lease vigente. No cambia su estado:
   * quien llama lo cierra tras darle veredicto. No pensado para extensión.
   * @param ttl antigüedad máxima de un trabajo pendiente
   * @param limit cantidad máxima de trabajos
   * @return los trabajos vencidos, del más viejo al más nuevo */
  @Override
  public List<RemoderationWorkItem> findExpired(java.time.Duration ttl, int limit) {
    return jdbc.query(
        """
        SELECT id, message_id, course_id, sender_id, candidate, context_json, attempts, enqueued_at
        FROM llm.moderation_remoderation_queue
        WHERE status = 'PENDING'
          AND next_attempt_at <= now()
          AND enqueued_at < now() - make_interval(secs => ?)
        ORDER BY enqueued_at
        LIMIT ?
        """,
        (rs, row) -> toItem(rs),
        (double) ttl.toSeconds(),
        limit);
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
            SELECT id, message_id, course_id, sender_id, candidate, context_json, attempts, enqueued_at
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
        rs.getInt("attempts"));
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
