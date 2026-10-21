package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia JDBC directa de {@link Conversation}, sin puerto — mismo estilo
 * que el resto de los repositorios del servicio ({@link
 * FunctionModelConfigRepository}, {@link AuditRepository}): no hay JPA en
 * `llm-service`. Portado de
 * `demoLLMSpringAi/.../repository/ConversacionRepository.java` (EP-05, ver
 * `docs/estado-implementacion/ep-05/conversations.md`). */
@Repository
public class ConversationRepository
    implements ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository {
  /** Capacidad inicial del SQL armado dinámicamente en {@link #find}. */
  private static final int SELECT_BASE_CAPACITY = 256;

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Contexto de organización validado para la operación. */
  private final OrganizationScopeContext organizationScope;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public ConversationRepository(JdbcTemplate jdbcParam) {
    this(jdbcParam, new OrganizationScopeContext("off"));
  }

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param organizationScopeParam contexto de organización del request */
  @Autowired
  public ConversationRepository(
      JdbcTemplate jdbcParam, OrganizationScopeContext organizationScopeParam) {
    this.jdbc = jdbcParam;
    this.organizationScope = organizationScopeParam;
  }

  /** Persiste una conversación de tutor.
   * @param conversation conversación a persistir.
   * @return la misma conversación recibida. */
  @Override
  public Conversation save(Conversation conversation) {
    jdbc.update(
        "insert into llm.conversations (id, course_cohort_id, learner_id, challenge_id, titulo,"
            + " estado, created_at, organization_id) values (?, ?, ?, ?, ?, ?, ?, ?)",
        conversation.id(),
        conversation.courseCohortId(),
        conversation.learnerId(),
        conversation.challengeId(),
        conversation.titulo(),
        conversation.estado(),
        conversation.createdAt(),
        organizationScope.requireOrganizationId());
    return conversation;
  }

  /** Busca una conversación por id.
   * @param id conversación a buscar.
   * @return la conversación si existe. */
  @Override
  public Optional<Conversation> findById(UUID id) {
    Optional<UUID> organizationId = organizationScope.organizationId();
    String sql =
        "select id, course_cohort_id, learner_id, challenge_id, titulo, estado, created_at, "
            + "organization_id from llm.conversations where id = ?";
    List<Object> params = new ArrayList<>();
    params.add(id);
    if (organizationId.isPresent()) {
      sql += " and organization_id = ?";
      params.add(organizationId.get());
    }
    return jdbc.query(sql, this::mapConversation, params.toArray()).stream().findFirst();
  }

  /** Lista conversaciones filtradas por alumno y cohorte.
   * @param learnerId alumno a filtrar, o {@code null}.
   * @param courseCohortId cohorte a filtrar, o {@code null}.
   * @return las conversaciones que cumplen el filtro, más recientes primero. */
  @Override
  public List<Conversation> find(UUID learnerId, UUID courseCohortId) {
    return find(learnerId, courseCohortId, null);
  }

  /** Lista conversaciones filtradas por alumno, cohorte y desafío.
   * @param learnerId alumno a filtrar, o {@code null}.
   * @param courseCohortId cohorte a filtrar, o {@code null}.
   * @param challengeId desafío a filtrar, o {@code null}.
   * @return las conversaciones que cumplen el filtro, más recientes primero. */
  @Override
  public List<Conversation> find(UUID learnerId, UUID courseCohortId, UUID challengeId) {
    StringBuilder sql =
        new StringBuilder(SELECT_BASE_CAPACITY)
            .append(
                "select id, course_cohort_id, learner_id, challenge_id, titulo, estado,"
                    + " created_at, organization_id from llm.conversations where organization_id = ?");
    List<Object> params = new ArrayList<>();
    params.add(organizationScope.requireOrganizationId());
    if (learnerId != null) {
      sql.append(" and learner_id = ?");
      params.add(learnerId);
    }
    if (courseCohortId != null) {
      sql.append(" and course_cohort_id = ?");
      params.add(courseCohortId);
    }
    if (challengeId != null) {
      sql.append(" and challenge_id = ?");
      params.add(challengeId);
    }
    sql.append(" order by created_at desc");
    return jdbc.query(
        sql.toString(),
        this::mapConversation,
        params.toArray());
  }

  private Conversation mapConversation(ResultSet rs, int row) throws SQLException {
    if (row < 0) {
      throw new SQLException("JDBC row number must be non-negative");
    }
    organizationScope.bindResourceOrganization(rs.getObject("organization_id", UUID.class));
    return new Conversation(
        new Conversation.Identity(
            rs.getObject("id", UUID.class),
            rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("learner_id", UUID.class),
            rs.getObject("challenge_id", UUID.class)),
        new Conversation.Details(
            rs.getString("titulo"),
            rs.getString("estado"),
            rs.getObject("created_at", OffsetDateTime.class)));
  }
}
