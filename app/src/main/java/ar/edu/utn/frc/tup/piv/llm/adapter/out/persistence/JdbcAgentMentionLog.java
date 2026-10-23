package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@link AgentMentionLogPort} sobre {@code llm.agent_mentions} (V65, V68, V179). */
@Repository
public class JdbcAgentMentionLog implements AgentMentionLogPort {
  /** Fingerprint, token y TTL de failed y de procesamiento. */
  private static final int PROTECTED_EXTRA_PARAMS = 4;
  /** Columnas que escriben tanto la reserva como el resultado final. */
  private static final String INSERT_COLUMNS =
      "insert into llm.agent_mentions (message_id, course_cohort_id, thread_id, sender_role,"
          + " actor_user_id, outcome, mention_text, reply_text, citations, request_id,"
          + " traceparent, source, context_type, context_id, trigger_message_id)"
          + " values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?)";
  /** Reemplazo de la fila en conflicto por los valores del pedido nuevo. */
  private static final String SET_FROM_EXCLUDED =
      " on conflict (message_id) do update set course_cohort_id = excluded.course_cohort_id,"
          + " thread_id = excluded.thread_id, sender_role = excluded.sender_role,"
          + " actor_user_id = excluded.actor_user_id, outcome = excluded.outcome,"
          + " mention_text = excluded.mention_text, reply_text = excluded.reply_text,"
          + " citations = excluded.citations, request_id = excluded.request_id,"
          + " traceparent = excluded.traceparent, source = excluded.source,"
          + " context_type = excluded.context_type, context_id = excluded.context_id,"
          + " trigger_message_id = excluded.trigger_message_id";
  /** Tipo de la lista de citas guardada en JSONB. */
  private static final TypeReference<List<Citation>> CITATION_LIST =
      new TypeReference<>() { };
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Serializa las citas a JSONB. */
  private final ObjectMapper json;
  /** Tope de {@code mention_text}, en caracteres (code points), #6684. */
  private final int mentionTextMaxChars;
  /** Segundos tras los que una reserva sin resultado se puede retomar. */
  private final int claimTtlSeconds;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param jsonParam serializador de las citas
   * @param mentionTextMaxCharsParam tope de {@code mention_text} (>= 1)
   * @param claimTtlSecondsParam vencimiento de una reserva (>= 1) */
  public JdbcAgentMentionLog(
      JdbcTemplate jdbcParam,
      ObjectMapper jsonParam,
      @Value("${llm.agent.mentions.mention-text-max-chars:2000}") int mentionTextMaxCharsParam,
      @Value("${llm.agent.mentions.claim-ttl-seconds:60}") int claimTtlSecondsParam) {
    if (mentionTextMaxCharsParam <= 0) {
      throw new IllegalArgumentException(
          "llm.agent.mentions.mention-text-max-chars debe ser >= 1: " + mentionTextMaxCharsParam);
    }
    if (claimTtlSecondsParam <= 0) {
      throw new IllegalArgumentException(
          "llm.agent.mentions.claim-ttl-seconds debe ser >= 1: " + claimTtlSecondsParam);
    }
    this.jdbc = jdbcParam;
    this.json = jsonParam;
    this.mentionTextMaxChars = mentionTextMaxCharsParam;
    this.claimTtlSeconds = claimTtlSecondsParam;
  }

  /** Inserta el resultado o completa la reserva del mismo mensaje; un
   * resultado ya final nunca se pisa.
   * @param entry mención y su resultado */
  @Override
  public void record(Entry entry) {
    jdbc.update(
        INSERT_COLUMNS + SET_FROM_EXCLUDED + " where llm.agent_mentions.outcome = 'processing'"
            + " and llm.agent_mentions.request_fingerprint is null",
        values(entry, entry.outcome()));
  }

  /** Inserta la reserva, o retoma una fallida o vencida de hace más de
   * {@code claim-ttl-seconds} (V179) o un {@code quota_exceeded} de un día UTC
   * anterior de la misma cohorte. Una sola sentencia: sin locks.
   * @param pending mención a reservar
   * @return {@code true} si se insertó o se retomó la fila */
  @Override
  public boolean claim(Entry pending) {
    Object[] values = values(pending, PROCESSING);
    Object[] params = new Object[values.length + 2];
    System.arraycopy(values, 0, params, 0, values.length);
    params[values.length] = claimTtlSeconds;
    params[values.length + 1] = claimTtlSeconds;
    return jdbc.update(
            INSERT_COLUMNS
                + SET_FROM_EXCLUDED
                + ", created_at = now() where llm.agent_mentions.course_cohort_id ="
                + " excluded.course_cohort_id and llm.agent_mentions.request_fingerprint is null"
                + " and ((llm.agent_mentions.outcome = 'failed'"
                + " and llm.agent_mentions.created_at < now() - make_interval(secs => ?))"
                + " or (llm.agent_mentions.outcome = 'processing'"
                + " and llm.agent_mentions.created_at < now() - make_interval(secs => ?))"
                + " or (llm.agent_mentions.outcome = 'quota_exceeded'"
                + " and llm.agent_mentions.created_at"
                + " < date_trunc('day', now() at time zone 'UTC') at time zone 'UTC'))",
            params)
        > 0;
  }

  /** @param messageId id del mensaje cuya reserva se descarta */
  @Override
  public void release(String messageId) {
    jdbc.update(
        "delete from llm.agent_mentions where message_id = ? and outcome = 'processing' and request_fingerprint is null",
        messageId);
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

  /** @param messageId id del mensaje del chat
   * @return la fila registrada, o vacío si todavía no se procesó */
  @Override
  public Optional<Recorded> find(String messageId) {
    return jdbc.query(
            "select course_cohort_id, outcome, reply_text, citations::text as citations,"
                + " created_at, actor_user_id, request_fingerprint, economic_error_code"
                + " from llm.agent_mentions where message_id = ?",
            (rs, row) ->
                new Recorded(
                    rs.getObject("course_cohort_id", UUID.class),
                    rs.getString("outcome"),
                    rs.getString("reply_text"),
                    citations(rs.getString("citations")),
                    rs.getObject("created_at", OffsetDateTime.class),
                    new FinancialIdentity(rs.getObject("actor_user_id", UUID.class),
                    rs.getString("request_fingerprint"),
                    rs.getString("economic_error_code"))),
            messageId)
        .stream()
        .findFirst();
  }

  /** @param pending mención
   * @param protection identidad y propietario
   * @return reserva nueva, o fallida o vencida de la misma identidad pasados
   *     {@code claim-ttl-seconds} */
  @Override
  public boolean claimProtected(Entry pending, Protection protection) {
    Object[] base = values(pending, PROCESSING);
    Object[] params = java.util.Arrays.copyOf(base, base.length + PROTECTED_EXTRA_PARAMS);
    Object[] extra = {protection.fingerprint(), protection.token(), claimTtlSeconds, claimTtlSeconds};
    System.arraycopy(extra, 0, params, base.length, extra.length);
    return jdbc.update("insert into llm.agent_mentions (message_id, course_cohort_id, thread_id, sender_role,"
        + " actor_user_id, outcome, mention_text, reply_text, citations, request_id, traceparent,"
        + " source, context_type, context_id, trigger_message_id, request_fingerprint, processing_token)"
        + " values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?)"
        + " on conflict (message_id) do update set processing_token = excluded.processing_token,"
        + " created_at = now(), request_id = excluded.request_id, traceparent = excluded.traceparent"
        + " where llm.agent_mentions.request_fingerprint = excluded.request_fingerprint"
        + " and llm.agent_mentions.course_cohort_id = excluded.course_cohort_id"
        + " and llm.agent_mentions.actor_user_id = excluded.actor_user_id"
        + " and ((llm.agent_mentions.outcome = 'failed'"
        + " and llm.agent_mentions.created_at < now() - make_interval(secs => ?))"
        + " or (llm.agent_mentions.outcome = 'processing'"
        + " and llm.agent_mentions.created_at < now() - make_interval(secs => ?)))", params) > 0;
  }

  /** @param entry resultado
   * @param protection propietario
   * @return solo el propietario vigente puede finalizar */
  @Override
  public boolean recordProtected(Entry entry, Protection protection) {
    return jdbc.update("update llm.agent_mentions set outcome = ?, reply_text = ?, citations = ?::jsonb,"
        + " economic_error_code = ? where message_id = ? and request_fingerprint = ?"
        + " and processing_token = ? and outcome = 'processing'", entry.outcome(), entry.replyText(),
        citationsJson(entry), protection.economicError(), entry.mention().messageId(),
        protection.fingerprint(), protection.token()) > 0;
  }

  /** @param messageId mensaje
   * @param protection propietario */
  @Override
  public void releaseProtected(String messageId, Protection protection) {
    jdbc.update("delete from llm.agent_mentions where message_id = ? and request_fingerprint = ?"
        + " and processing_token = ? and outcome = 'processing'", messageId, protection.fingerprint(), protection.token());
  }

  /** Corta en un límite de code point para no partir un emoji a la mitad.
   * @param text texto de la mención, o {@code null}
   * @param maxChars tope en code points
   * @return el texto, recortado si supera el tope */
  static String truncate(String text, int maxChars) {
    if (text == null || text.codePointCount(0, text.length()) <= maxChars) {
      return text;
    }
    return text.substring(0, text.offsetByCodePoints(0, maxChars));
  }

  private Object[] values(Entry entry, String outcome) {
    return new Object[] {
      entry.mention().messageId(),
      entry.mention().courseCohortId(),
      entry.mention().threadId(),
      entry.mention().senderRole(),
      entry.mention().actorUserId(),
      outcome,
      truncate(entry.mention().mentionText(), mentionTextMaxChars),
      entry.replyText(),
      citationsJson(entry),
      entry.requestId(),
      entry.traceparent(),
      entry.mention().place().source(),
      entry.mention().place().contextType(),
      entry.mention().place().contextId(),
      entry.mention().place().triggerMessageId()
    };
  }

  private List<Citation> citations(String jsonText) {
    try {
      return json.readValue(jsonText, CITATION_LIST);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudieron leer las citas guardadas", exception);
    }
  }

  private String citationsJson(Entry entry) {
    try {
      return json.writeValueAsString(entry.citations());
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudieron serializar las citas", exception);
    }
  }
}
