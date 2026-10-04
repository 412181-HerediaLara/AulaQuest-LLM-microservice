package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@link AgentMentionLogPort} sobre {@code llm.agent_mentions} (V65). */
@Repository
public class JdbcAgentMentionLog implements AgentMentionLogPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Serializa las citas a JSONB. */
  private final ObjectMapper json;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param jsonParam serializador de las citas */
  public JdbcAgentMentionLog(JdbcTemplate jdbcParam, ObjectMapper jsonParam) {
    this.jdbc = jdbcParam;
    this.json = jsonParam;
  }

  /** Inserta la mención; un {@code message_id} repetido se ignora.
   * @param entry mención y su resultado */
  @Override
  public void record(Entry entry) {
    jdbc.update(
        "insert into llm.agent_mentions (message_id, course_cohort_id, thread_id, sender_role,"
            + " actor_user_id, outcome, mention_text, reply_text, citations, request_id,"
            + " traceparent) values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)"
            + " on conflict (message_id) do nothing",
        entry.mention().messageId(),
        entry.mention().courseCohortId(),
        entry.mention().threadId(),
        entry.mention().senderRole(),
        entry.mention().actorUserId(),
        entry.outcome(),
        entry.mention().mentionText(),
        entry.replyText(),
        citationsJson(entry),
        entry.requestId(),
        entry.traceparent());
  }

  /** Borra por lotes para no tomar un lock largo sobre la tabla.
   * @param cutoff instante límite (exclusivo)
   * @param batchSize máximo de filas a borrar
   * @return filas borradas */
  @Override
  public int purgeOlderThan(OffsetDateTime cutoff, int batchSize) {
    return jdbc.update(
        "delete from llm.agent_mentions where id in (select id from llm.agent_mentions"
            + " where created_at < ? order by created_at limit ?)",
        cutoff,
        batchSize);
  }

  private String citationsJson(Entry entry) {
    try {
      return json.writeValueAsString(entry.citations());
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudieron serializar las citas", exception);
    }
  }
}
