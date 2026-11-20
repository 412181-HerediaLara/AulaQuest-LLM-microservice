package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatConversationPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@link AgentChatConversationPort} sobre las conversaciones (V272, V300). */
@Repository
public class JdbcAgentChatConversations implements AgentChatConversationPort {
  /** Columnas que se leen de una conversación. */
  private static final String COLUMNS = "id, title, created_at, updated_at, pinned_at";
  /** Filtro obligatorio de dueño de la conversación. */
  private static final String OWNER = " where organization_id = ? and course_cohort_id = ? and learner_id = ?";
  /** Filtro del dueño y de una conversación puntual. */
  private static final String OWNED_ID = OWNER + " and id = ?";
  /** Conversaciones del dueño, la de actividad más reciente primero. */
  private static final String BY_ACTIVITY = "select " + COLUMNS + " from llm.agent_chat_conversations" + OWNER
      + " order by updated_at desc, id";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Organización activa, que acota cada consulta. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio
   * @param organizationsParam organización del pedido */
  public JdbcAgentChatConversations(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<Conversation> list(UUID courseCohortId, UUID learnerId) {
    return jdbc.query(BY_ACTIVITY, (rs, n) -> map(rs), organizations.organizationFilter(), courseCohortId,
        learnerId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Conversation> mostRecent(UUID courseCohortId, UUID learnerId) {
    return jdbc.query(BY_ACTIVITY + " limit 1", (rs, n) -> map(rs), organizations.organizationFilter(),
        courseCohortId, learnerId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Conversation create(UUID courseCohortId, UUID learnerId, String title) {
    return jdbc.queryForObject("insert into llm.agent_chat_conversations (organization_id, course_cohort_id,"
        + " learner_id, title) values (?, ?, ?, ?) returning " + COLUMNS, (rs, n) -> map(rs),
        organizations.organizationForWrite(), courseCohortId, learnerId, title);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Conversation> rename(UUID id, UUID courseCohortId, UUID learnerId, String title) {
    return jdbc.query("update llm.agent_chat_conversations set title = ?" + OWNED_ID
        + " returning " + COLUMNS, (rs, n) -> map(rs), title, organizations.organizationFilter(),
        courseCohortId, learnerId, id).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Conversation> pin(UUID id, Owner owner, boolean pinned) {
    return jdbc.query("update llm.agent_chat_conversations"
        + " set pinned_at = case when ? then coalesce(pinned_at, now()) end" + OWNED_ID
        + " returning " + COLUMNS, (rs, n) -> map(rs), pinned, organizations.organizationFilter(),
        owner.courseCohortId(), owner.learnerId(), id).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean delete(UUID id, UUID courseCohortId, UUID learnerId) {
    return jdbc.update("delete from llm.agent_chat_conversations" + OWNED_ID,
        organizations.organizationFilter(), courseCohortId, learnerId, id) > 0;
  }

  /** {@inheritDoc} */
  @Override
  public boolean exists(UUID id, UUID courseCohortId, UUID learnerId) {
    return !jdbc.queryForList("select id from llm.agent_chat_conversations" + OWNED_ID, UUID.class,
        organizations.organizationFilter(), courseCohortId, learnerId, id).isEmpty();
  }

  /** {@inheritDoc} */
  @Override
  public int adoptLoose(UUID conversationId, Owner owner) {
    int messages = jdbc.update("update llm.agent_chat_messages set conversation_id = ?"
        + " where course_cohort_id = ? and learner_id = ? and conversation_id is null"
        + " and (organization_id = ? or organization_id is null)", conversationId, owner.courseCohortId(),
        owner.learnerId(), organizations.organizationFilter());
    jdbc.update("update llm.notebook_conversation_sources set conversation_id = ?"
        + " where organization_id = ? and course_cohort_id = ? and learner_id = ? and conversation_id is null"
        + " and not exists (select 1 from llm.notebook_conversation_sources taken where taken.conversation_id = ?)",
        conversationId, organizations.organizationFilter(), owner.courseCohortId(), owner.learnerId(),
        conversationId);
    return messages;
  }

  /** {@inheritDoc} */
  @Override
  public void lockOwner(UUID courseCohortId, UUID learnerId) {
    jdbc.queryForList("select pg_advisory_xact_lock(hashtextextended(?, 0))",
        "conversations:" + courseCohortId + ":" + learnerId);
  }

  private static Conversation map(ResultSet rs) throws SQLException {
    return new Conversation(rs.getObject("id", UUID.class), rs.getString("title"),
        rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class),
        rs.getObject("pinned_at", OffsetDateTime.class));
  }
}
