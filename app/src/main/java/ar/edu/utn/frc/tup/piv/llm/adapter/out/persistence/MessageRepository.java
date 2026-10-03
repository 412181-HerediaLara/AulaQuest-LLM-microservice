package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Persistencia JDBC directa de {@link Message}, sin puerto — ver {@link
 * ConversationRepository}. Portado de
 * `demoLLMSpringAi/.../repository/MensajeRepository.java`. */
@Repository
public class MessageRepository
    implements ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository {

  /** Mapeador JDBC de filas de messages a Message. */
  private static final RowMapper<Message> ROW_MAPPER =
      new RowMapper<>() {
        @Override
        public Message mapRow(ResultSet rs, int rowNum) throws SQLException {
          return new Message(
              new Message.Core(
                  rs.getObject("id", UUID.class),
                  rs.getObject("conversation_id", UUID.class),
                  rs.getString("rol"),
                  rs.getString("contenido"),
                  rs.getObject("created_at", OffsetDateTime.class)),
              new Message.Audit(
                  rs.getObject("attempt_id", UUID.class),
                  rs.getString("trace_id"),
                  rs.getString("origen")),
              new Message.Execution(
                  rs.getString("modelo"),
                  rs.getString("prompt_version"),
                  rs.getObject("latencia_ms", Long.class),
                  rs.getString("motivo_incidente")));
        }
      };

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public MessageRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Persiste un mensaje con metadatos de auditoría.
   * @param message mensaje a persistir.
   * @return el mismo mensaje recibido. */
  @Override
  public Message save(Message message) {
    jdbc.update(
        "insert into llm.messages (id, conversation_id, rol, contenido, created_at, "
            + "attempt_id, trace_id, origen, modelo, prompt_version, latencia_ms, motivo_incidente) "
            + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        message.id(),
        message.conversationId(),
        message.rol(),
        message.contenido(),
        message.timestamp(),
        message.attemptId(),
        message.traceId(),
        message.origen(),
        message.modelo(),
        message.promptVersion(),
        message.latenciaMs(),
        message.motivoIncidente());
    return message;
  }

  /** Persiste múltiples mensajes en orden de manera atómica.
   * @param messages mensajes a persistir.
   * @return los mismos mensajes recibidos. */
  @Override
  @Transactional
  public List<Message> saveAll(List<Message> messages) {
    if (messages != null) {
      for (Message message : messages) {
        save(message);
      }
    }
    return messages;
  }

  /** Lista los mensajes de una conversación, en orden cronológico.
   * @param conversationId conversación a consultar.
   * @return los mensajes de la conversación. */
  @Override
  public List<Message> findByConversationId(UUID conversationId) {
    return jdbc.query(
        "select id, conversation_id, rol, contenido, created_at, attempt_id, trace_id, "
            + "origen, modelo, prompt_version, latencia_ms, motivo_incidente from llm.messages "
            + "where conversation_id = ? order by created_at asc",
        ROW_MAPPER,
        conversationId);
  }

  /** Lista únicamente los últimos mensajes de una conversación.
   * @param conversationId conversación a consultar.
   * @param limit cantidad máxima de mensajes recientes a recuperar.
   * @return los últimos mensajes en orden cronológico. */
  @Override
  public List<Message> findRecentByConversationId(UUID conversationId, int limit) {
    return jdbc.query(
        "select id, conversation_id, rol, contenido, created_at, attempt_id, trace_id, "
            + "origen, modelo, prompt_version, latencia_ms, motivo_incidente from "
            + "(select * from llm.messages where conversation_id = ? order by created_at desc limit ?) sub "
            + "order by created_at asc",
        ROW_MAPPER,
        conversationId,
        limit);
  }

  /** Lista los mensajes asociados a un intento específico.
   * @param attemptId intento a consultar.
   * @return los mensajes del intento. */
  @Override
  public List<Message> findByAttemptId(UUID attemptId) {
    return jdbc.query(
        "select id, conversation_id, rol, contenido, created_at, attempt_id, trace_id, "
            + "origen, modelo, prompt_version, latencia_ms, motivo_incidente from llm.messages "
            + "where attempt_id = ? order by created_at asc",
        ROW_MAPPER,
        attemptId);
  }

  /** Cuenta mensajes válidos del alumno en un desafío sin N+1.
   * @param learnerId alumno
   * @param courseCohortId cohorte del curso
   * @param challengeId desafío
   * @param conversations repositorio de fallback
   * @return cantidad de mensajes válidos */
  @Override
  public long countValidStudentMessagesForChallenge(
      UUID learnerId,
      UUID courseCohortId,
      UUID challengeId,
      ConversationRepository conversations) {
    if (courseCohortId == null) {
      String sql =
          "select count(m.id) from llm.messages m "
              + "join llm.conversations c on m.conversation_id = c.id "
              + "where c.learner_id = ? and c.challenge_id = ? and m.rol = 'alumno' "
              + "and not exists ("
              + "select 1 from llm.messages m2 where m2.conversation_id = m.conversation_id "
              + "and m2.attempt_id = m.attempt_id and m2.origen = 'guardrail_input')";
      Long count = jdbc.queryForObject(sql, Long.class, learnerId, challengeId);
      return count != null ? count : 0L;
    }
    String sql =
        "select count(m.id) from llm.messages m "
            + "join llm.conversations c on m.conversation_id = c.id "
            + "where c.learner_id = ? and c.challenge_id = ? and c.course_cohort_id = ? "
            + "and m.rol = 'alumno' and not exists ("
            + "select 1 from llm.messages m2 where m2.conversation_id = m.conversation_id "
            + "and m2.attempt_id = m.attempt_id and m2.origen = 'guardrail_input')";
    Long count = jdbc.queryForObject(sql, Long.class, learnerId, challengeId, courseCohortId);
    return count != null ? count : 0L;
  }
}
