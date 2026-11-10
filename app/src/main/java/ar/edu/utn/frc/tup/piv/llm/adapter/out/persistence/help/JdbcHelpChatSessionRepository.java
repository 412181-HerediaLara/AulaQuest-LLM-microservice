package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatSessionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSession;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Repositorio JDBC de sesiones de chat de ayuda. */
@Repository
public class JdbcHelpChatSessionRepository implements HelpChatSessionRepositoryPort {

  /** Plantilla JDBC de base de datos. */
  private final JdbcTemplate jdbc;

  /** Mapeador de filas de llm.help_chat_sessions. */
  private final RowMapper<HelpChatSession> rowMapper = (rs, rowNum) -> {
    UUID id = rs.getObject("id", UUID.class);
    UUID organizationId = rs.getObject("organization_id", UUID.class);
    UUID userId = rs.getObject("user_id", UUID.class);
    HelpAudience audience = HelpAudience.valueOf(rs.getString("audience"));
    Instant createdAt = rs.getTimestamp("created_at").toInstant();
    Instant lastActivityAt = rs.getTimestamp("last_activity_at").toInstant();
    Instant expiresAt = rs.getTimestamp("expires_at").toInstant();
    String lastFeature = rs.getString("last_feature_number");
    return new HelpChatSession(
        id, organizationId, userId, audience, createdAt, lastActivityAt, expiresAt, lastFeature,
        rs.getString("pending_options"), rs.getString("pending_continuation"));
  };

  /** @param jdbcParam plantilla JDBC */
  public JdbcHelpChatSessionRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Persiste una nueva sesión.
   * @param session entidad de sesión
   * @return sesión persistida
   */
  @Override
  public HelpChatSession save(HelpChatSession session) {
    String sql = """
        INSERT INTO llm.help_chat_sessions (
          id, organization_id, user_id, audience, created_at, last_activity_at, expires_at,
          last_feature_number
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        """;
    jdbc.update(
        sql,
        session.id(),
        session.organizationId(),
        session.userId(),
        session.audience().name(),
        Timestamp.from(session.createdAt()),
        Timestamp.from(session.lastActivityAt()),
        Timestamp.from(session.expiresAt()),
        session.lastFeatureNumber());
    return session;
  }

  /** Busca una sesión por organización y usuario.
   * @param id identificador de la sesión
   * @param organizationId organización del usuario
   * @param userId usuario autenticado
   * @return sesión si existe
   */
  @Override
  public Optional<HelpChatSession> findByIdAndOrganizationAndUser(UUID id, UUID organizationId, UUID userId) {
    String sql = "SELECT * FROM llm.help_chat_sessions WHERE id = ? AND organization_id = ? AND user_id = ?";
    try {
      return Optional.ofNullable(jdbc.queryForObject(sql, rowMapper, id, organizationId, userId));
    } catch (EmptyResultDataAccessException e) {
      return Optional.empty();
    }
  }

  /** Actualiza actividad y vencimiento.
   * @param id identificador de sesión
   * @param lastActivityAt instante de actividad
   * @param expiresAt nuevo vencimiento
   * @param lastFeatureNumber última funcionalidad, o null
   */
  @Override
  public void updateActivity(UUID id, Instant lastActivityAt, Instant expiresAt, String lastFeatureNumber) {
    String sql = "UPDATE llm.help_chat_sessions SET last_activity_at = ?, expires_at = ?, "
        + "last_feature_number = COALESCE(?, last_feature_number) WHERE id = ?";
    jdbc.update(sql, Timestamp.from(lastActivityAt), Timestamp.from(expiresAt), lastFeatureNumber, id);
  }

  /** Guarda o limpia lo pendiente de la conversación.
   * @param id identificador de sesión
   * @param options funcionalidades ofrecidas, o null
   * @param continuation resto de una respuesta larga, o null
   */
  @Override
  public void updatePending(UUID id, String options, String continuation) {
    jdbc.update("UPDATE llm.help_chat_sessions SET pending_options = ?, pending_continuation = ? WHERE id = ?",
        options, continuation, id);
  }

  /** Elimina una sesión verificando organización y usuario.
   * @param id identificador de sesión
   * @param organizationId organización del usuario
   * @param userId usuario propietario
   * @return cantidad eliminada
   */
  @Override
  public int deleteByIdAndOrganizationAndUser(UUID id, UUID organizationId, UUID userId) {
    String sql = "DELETE FROM llm.help_chat_sessions WHERE id = ? AND organization_id = ? AND user_id = ?";
    return jdbc.update(sql, id, organizationId, userId);
  }

  /** Elimina sesiones vencidas.
   * @param now instante de corte
   * @return cantidad depurada
   */
  @Override
  public int deleteExpired(Instant now) {
    String sql = "DELETE FROM llm.help_chat_sessions WHERE expires_at < ?";
    return jdbc.update(sql, Timestamp.from(now));
  }
}
