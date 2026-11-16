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

/** {@link AgentChatConversationPort} sobre {@code llm.agent_chat_conversations} (V267). */
@Repository
public class JdbcAgentChatConversations implements AgentChatConversationPort {
  /** Columnas que se leen de una conversación. */
  private static final String COLUMNS = "id, title, created_at, updated_at";
  /** Filtro obligatorio de dueño de la conversación. */
  private static final String OWNER = " where organization_id = ? and course_cohort_id = ? and learner_id = ?";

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
    return jdbc.query("select " + COLUMNS + " from llm.agent_chat_conversations" + OWNER
        + " order by updated_at desc, id", (rs, n) -> map(rs),
        organizations.organizationFilter(), courseCohortId, learnerId);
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
    return jdbc.query("update llm.agent_chat_conversations set title = ?" + OWNER + " and id = ?"
        + " returning " + COLUMNS, (rs, n) -> map(rs), title, organizations.organizationFilter(),
        courseCohortId, learnerId, id).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean delete(UUID id, UUID courseCohortId, UUID learnerId) {
    return jdbc.update("delete from llm.agent_chat_conversations" + OWNER + " and id = ?",
        organizations.organizationFilter(), courseCohortId, learnerId, id) > 0;
  }

  /** {@inheritDoc} */
  @Override
  public boolean exists(UUID id, UUID courseCohortId, UUID learnerId) {
    return !jdbc.queryForList("select id from llm.agent_chat_conversations" + OWNER + " and id = ?", UUID.class,
        organizations.organizationFilter(), courseCohortId, learnerId, id).isEmpty();
  }

  private static Conversation map(ResultSet rs) throws SQLException {
    return new Conversation(rs.getObject("id", UUID.class), rs.getString("title"),
        rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class));
  }
}
