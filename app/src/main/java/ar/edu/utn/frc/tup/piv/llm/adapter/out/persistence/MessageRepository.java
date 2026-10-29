package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Persistencia JDBC directa de {@link Message}, sin puerto — ver {@link
 * ConversationRepository}. Portado de
 * `demoLLMSpringAi/.../repository/MensajeRepository.java`. */
@Repository
public class MessageRepository
    implements ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository {
  /** Initial capacity for the recent-message SQL statement. */
  private static final int RECENT_SELECT_INITIAL_CAPACITY = 640;

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Contexto de organización validado para la operación. */
  private final OrganizationScopeContext organizationScope;


  /** @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param organizationScopeParam contexto de organización del request */
  @Autowired
  public MessageRepository(
      JdbcTemplate jdbcParam, OrganizationScopeContext organizationScopeParam) {
    this.jdbc = jdbcParam;
    this.organizationScope = organizationScopeParam;
  }

  /** Persiste un mensaje con metadatos de auditoría.
   * @param message mensaje a persistir.
   * @return el mismo mensaje recibido. */
  @Override
  public Message save(Message message) {
    UUID organizationId =
        organizationScope.optionalOrganizationFilter().orElseGet(() -> findConversationOrganization(message));
    int inserted =
        jdbc.update(
            "insert into llm.messages (id, conversation_id, rol, contenido, created_at, "
                + "attempt_id, trace_id, origen, modelo, prompt_version, latencia_ms, motivo_incidente) "
                + "select ?, c.id, ?, ?, ?, ?, ?, ?, ?, ?, ?, ? from llm.conversations c "
                + "where c.id = ? and c.organization_id is not distinct from coalesce(?::uuid, c.organization_id)",
        message.id(),
        message.rol(),
        message.contenido(),
        message.timestamp(),
        message.attemptId(),
        message.traceId(),
        message.origen(),
        message.modelo(),
        message.promptVersion(),
        message.latenciaMs(),
        message.motivoIncidente(),
        message.conversationId(),
        organizationId);
    if (inserted == 0) {
      throw new ResourceNotFoundException(
          "Conversación no encontrada: " + message.conversationId());
    }
    return message;
  }

  private UUID findConversationOrganization(Message message) {
    List<UUID> organizations =
        jdbc.queryForList(
            "select organization_id from llm.conversations where id = ?",
            UUID.class,
            message.conversationId());
    if (organizations.isEmpty()) {
      throw new ResourceNotFoundException(
          "Conversación no encontrada: " + message.conversationId());
    }
    UUID organizationId = organizations.get(0);
    organizationScope.bindResourceOrganization(organizationId);
    return organizationId;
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
    Optional<UUID> organizationId = organizationScope.optionalOrganizationFilter();
    String sql =
        "select m.id, m.conversation_id, m.rol, m.contenido, m.created_at, m.attempt_id, "
            + "m.trace_id, m.origen, m.modelo, m.prompt_version, m.latencia_ms, "
            + "m.motivo_incidente, c.organization_id as conversation_organization_id "
            + "from llm.messages m join llm.conversations c on c.id = m.conversation_id "
            + "where m.conversation_id = ?";
    if (organizationId.isPresent()) {
      sql += " and c.organization_id is not distinct from coalesce(?::uuid, c.organization_id)";
      return jdbc.query(sql + " order by m.created_at asc", this::mapMessage,
          conversationId, organizationId.get());
    }
    return jdbc.query(sql + " order by m.created_at asc", this::mapMessage, conversationId);
  }

  /** Lista únicamente los últimos mensajes de una conversación.
   * @param conversationId conversación a consultar.
   * @param limit cantidad máxima de mensajes recientes a recuperar.
   * @return los últimos mensajes en orden cronológico. */
  @Override
  public List<Message> findRecentByConversationId(UUID conversationId, int limit) {
    Optional<UUID> organizationId = organizationScope.optionalOrganizationFilter();
    StringBuilder sql =
        new StringBuilder(RECENT_SELECT_INITIAL_CAPACITY)
            .append(
                "select id, conversation_id, rol, contenido, created_at, attempt_id, trace_id, "
                    + "origen, modelo, prompt_version, latencia_ms, motivo_incidente, "
                    + "conversation_organization_id from (select m.id, m.conversation_id, m.rol, "
                    + "m.contenido, m.created_at, m.attempt_id, m.trace_id, m.origen, m.modelo, "
                    + "m.prompt_version, m.latencia_ms, m.motivo_incidente, "
                    + "c.organization_id as conversation_organization_id from llm.messages m "
                    + "join llm.conversations c on c.id = m.conversation_id "
                    + "where m.conversation_id = ?");
    if (organizationId.isPresent()) {
      sql.append(" and c.organization_id is not distinct from coalesce(?::uuid, c.organization_id)");
    }
    sql.append(" order by m.created_at desc limit ?) sub order by created_at asc");
    if (organizationId.isPresent()) {
      return jdbc.query(sql.toString(), this::mapMessage,
          conversationId, organizationId.get(), limit);
    }
    return jdbc.query(sql.toString(), this::mapMessage, conversationId, limit);
  }

  /** Lista los mensajes asociados a un intento específico.
   * @param attemptId intento a consultar.
   * @return los mensajes del intento. */
  @Override
  public List<Message> findByAttemptId(UUID attemptId) {
    UUID organizationId = organizationScope.organizationFilter();
    return jdbc.query(
        "select m.id, m.conversation_id, m.rol, m.contenido, m.created_at, m.attempt_id, "
            + "m.trace_id, m.origen, m.modelo, m.prompt_version, m.latencia_ms, "
            + "m.motivo_incidente, c.organization_id as conversation_organization_id "
            + "from llm.messages m join llm.conversations c on c.id = m.conversation_id "
            + "where m.attempt_id = ? and c.organization_id"
            + " is not distinct from coalesce(?::uuid, c.organization_id) order by m.created_at asc",
        this::mapMessage,
        attemptId,
        organizationId);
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
    UUID organizationId = organizationScope.organizationFilter();
    if (courseCohortId == null) {
      String sql =
          "select count(m.id) from llm.messages m "
              + "join llm.conversations c on m.conversation_id = c.id "
              + "where c.organization_id"
              + " is not distinct from coalesce(?::uuid, c.organization_id) and c.learner_id = ? and c.challenge_id = ? "
              + "and m.rol = 'alumno' "
              + "and (m.origen is null or m.origen != 'guardrail_input')";
      Long count = jdbc.queryForObject(sql, Long.class, organizationId, learnerId, challengeId);
      return count != null ? count : 0L;
    }
    String sql =
        "select count(m.id) from llm.messages m "
            + "join llm.conversations c on m.conversation_id = c.id "
            + "where c.organization_id"
            + " is not distinct from coalesce(?::uuid, c.organization_id) and c.learner_id = ? and c.challenge_id = ? "
            + "and c.course_cohort_id = ? "
            + "and m.rol = 'alumno' and (m.origen is null or m.origen != 'guardrail_input')";
    Long count =
        jdbc.queryForObject(
            sql, Long.class, organizationId, learnerId, challengeId, courseCohortId);
    return count != null ? count : 0L;
  }

  private Message mapMessage(ResultSet rs, int rowNum) throws SQLException {
    if (rowNum < 0) {
      throw new SQLException("JDBC row number must be non-negative");
    }
    organizationScope.bindResourceOrganization(
        rs.getObject("conversation_organization_id", UUID.class));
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
}
