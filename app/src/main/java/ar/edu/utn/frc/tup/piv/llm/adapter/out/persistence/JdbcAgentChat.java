package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** {@link AgentChatPort} sobre {@code llm.agent_chat_messages} (V212). */
@Repository
public class JdbcAgentChat implements AgentChatPort {
  /** Columnas que se leen de un mensaje. */
  private static final String COLUMNS =
      "id, role, content, reply_kind, citations::text as citations, created_at, request_key";
  /** Últimos mensajes de la conversación por defecto del alumno en el curso; en un
   * mismo instante, la pregunta antes que la respuesta. */
  private static final String RECENT_SQL = "select " + COLUMNS + " from llm.agent_chat_messages"
      + " where organization_id = ? and course_cohort_id = ? and learner_id = ? and conversation_id is null"
      + " order by created_at desc, (role = 'student') asc limit ?";
  /** Lo mismo, de una conversación del cuaderno. */
  private static final String RECENT_IN_CONVERSATION_SQL = "select " + COLUMNS
      + " from llm.agent_chat_messages"
      + " where organization_id = ? and course_cohort_id = ? and learner_id = ? and conversation_id = ?"
      + " order by created_at desc, (role = 'student') asc limit ?";
  /** Las dos filas de un turno. */
  private static final String TURN_SQL = "select " + COLUMNS + " from llm.agent_chat_messages"
      + " where organization_id = ? and course_cohort_id = ? and learner_id = ? and request_key = ?";
  /** Una respuesta del agente al alumno: misma consulta que un turno, por id. */
  private static final String AGENT_MESSAGE_SQL = TURN_SQL.replace("request_key = ?", "id = ? and role = 'agent'");
  /** Alta de un mensaje. */
  private static final String INSERT = "insert into llm.agent_chat_messages (organization_id, course_cohort_id,"
      + " learner_id, role, content, reply_kind, citations, request_key, request_id, traceparent,"
      + " created_at, conversation_id) values (?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?)";
  /** El turno mueve la conversación al tope de la lista. */
  private static final String TOUCH_CONVERSATION = "update llm.agent_chat_conversations"
      + " set updated_at = greatest(updated_at, ?) where id = ?";
  /** Tipo de la lista de citas en JSON. */
  private static final TypeReference<List<Citation>> CITATION_LIST = new TypeReference<>() { };

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Serializador de las citas. */
  private final ObjectMapper json;
  /** Las dos filas del turno van juntas o no va ninguna. */
  private final TransactionTemplate transactions;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio
   * @param jsonParam serializador de las citas
   * @param manager transacciones del datasource propio
   * @param organizationsParam organización del pedido */
  public JdbcAgentChat(JdbcTemplate jdbcParam, ObjectMapper jsonParam, PlatformTransactionManager manager,
      OrganizationScopeContext organizationsParam) {
    this.organizations = organizationsParam;
    this.jdbc = jdbcParam;
    this.json = jsonParam;
    this.transactions = new TransactionTemplate(manager);
  }

  /** {@inheritDoc} */
  @Override
  public List<Message> recent(UUID courseCohortId, UUID learnerId, int limit) {
    List<Message> newestFirst = new ArrayList<>(
        jdbc.query(RECENT_SQL, (rs, n) -> message(rs), organizations.organizationFilter(), courseCohortId, learnerId, limit));
    Collections.reverse(newestFirst);
    return List.copyOf(newestFirst);
  }

  /** {@inheritDoc} */
  @Override
  public List<Message> recent(UUID courseCohortId, UUID learnerId, UUID conversationId, int limit) {
    if (conversationId == null) {
      return recent(courseCohortId, learnerId, limit);
    }
    List<Message> newestFirst = new ArrayList<>(jdbc.query(RECENT_IN_CONVERSATION_SQL, (rs, n) -> message(rs),
        organizations.organizationFilter(), courseCohortId, learnerId, conversationId, limit));
    Collections.reverse(newestFirst);
    return List.copyOf(newestFirst);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Turn> turn(UUID courseCohortId, UUID learnerId, UUID requestKey) {
    Message question = null;
    Message reply = null;
    for (Message message : jdbc.query(TURN_SQL, (rs, n) -> message(rs), organizations.organizationFilter(), courseCohortId, learnerId,
        requestKey)) {
      if (STUDENT.equals(message.role())) {
        question = message;
      } else {
        reply = message;
      }
    }
    return question == null || reply == null ? Optional.empty() : Optional.of(new Turn(question, reply));
  }

  /** {@inheritDoc} */
  @Override
  public Turn save(UUID courseCohortId, UUID learnerId, NewTurn turn) {
    return save(courseCohortId, learnerId, null, turn);
  }

  /** {@inheritDoc} */
  @Override
  public Turn save(UUID courseCohortId, UUID learnerId, UUID conversationId, NewTurn turn) {
    AgentChatPort.Answer answer = turn.answer();
    String citations = citationsJson(answer.citations());
    UUID organization = organizations.organizationForWrite();
    try {
      transactions.executeWithoutResult(status -> {
        jdbc.update(INSERT, organization, courseCohortId, learnerId, STUDENT, turn.question(), null, "[]",
            turn.requestKey(), turn.requestId(), turn.traceparent(), turn.askedAt(), conversationId);
        jdbc.update(INSERT, organization, courseCohortId, learnerId, AGENT, answer.text(), answer.kind(), citations,
            turn.requestKey(), turn.requestId(), turn.traceparent(), answer.at(), conversationId);
        if (conversationId != null) {
          jdbc.update(TOUCH_CONVERSATION, answer.at(), conversationId);
        }
      });
    } catch (DuplicateKeyException repeated) {
      // Otro pedido con la misma clave guardó primero: manda el suyo.
      return turn(courseCohortId, learnerId, turn.requestKey()).orElseThrow(() -> repeated);
    }
    return turn(courseCohortId, learnerId, turn.requestKey())
        .orElseThrow(() -> new IllegalStateException("El turno recién guardado no se pudo leer"));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Message> agentMessage(UUID courseCohortId, UUID learnerId, UUID messageId) {
    return jdbc.query(AGENT_MESSAGE_SQL, (rs, n) -> message(rs), organizations.organizationFilter(),
        courseCohortId, learnerId, messageId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public int deleteMessages(UUID courseCohortId, UUID learnerId, UUID conversationId) {
    return jdbc.update("delete from llm.agent_chat_messages where organization_id = ? and course_cohort_id = ?"
        + " and learner_id = ? and conversation_id is not distinct from ?", organizations.organizationFilter(),
        courseCohortId, learnerId, conversationId);
  }

  private Message message(ResultSet rs) throws SQLException {
    return new Message(rs.getObject("id", UUID.class), rs.getString("role"), rs.getString("content"),
        new MessageDetails(rs.getString("reply_kind"), citations(rs.getString("citations"))),
        rs.getObject("created_at", OffsetDateTime.class), rs.getObject("request_key", UUID.class));
  }

  private List<Citation> citations(String jsonText) {
    try {
      return json.readValue(jsonText, CITATION_LIST);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudieron leer las citas del chat", exception);
    }
  }

  private String citationsJson(List<Citation> citations) {
    try {
      return json.writeValueAsString(citations);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudieron serializar las citas del chat", exception);
    }
  }
}
