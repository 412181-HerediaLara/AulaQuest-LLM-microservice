package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatMessageRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatMessage;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Adaptador JDBC para mensajes de chat de ayuda. */
@Repository
public class JdbcHelpChatMessageRepository implements HelpChatMessageRepositoryPort {

  /** Plantilla JDBC de base de datos. */
  private final JdbcTemplate jdbc;

  /** Mapeador de filas de llm.help_chat_messages. */
  private final RowMapper<HelpChatMessage> rowMapper = (rs, rowNum) -> {
    UUID id = rs.getObject("id", UUID.class);
    UUID sessionId = rs.getObject("session_id", UUID.class);
    String role = rs.getString("role");
    String content = rs.getString("content");
    Instant createdAt = rs.getTimestamp("created_at").toInstant();
    return new HelpChatMessage(id, sessionId, role, content, createdAt);
  };

  /** @param jdbcParam plantilla JDBC */
  public JdbcHelpChatMessageRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Guarda un mensaje en el historial.
   * @param message mensaje a guardar
   * @return mensaje persistido
   */
  @Override
  public HelpChatMessage save(HelpChatMessage message) {
    String sql = """
        INSERT INTO llm.help_chat_messages (id, session_id, role, content, created_at)
        VALUES (?, ?, ?, ?, ?)
        """;
    jdbc.update(
        sql,
        message.id(),
        message.sessionId(),
        message.role().toLowerCase(Locale.ROOT),
        message.content(),
        Timestamp.from(message.createdAt()));
    return message;
  }

  /** Obtiene mensajes de una sesión ordenados por fecha.
   * @param sessionId identificador de la sesión
   * @return lista de mensajes
   */
  @Override
  public List<HelpChatMessage> findBySessionIdOrderByCreatedAtAsc(UUID sessionId) {
    String sql = """
        SELECT * FROM llm.help_chat_messages
        WHERE session_id = ?
        ORDER BY created_at ASC
        """;
    return jdbc.query(sql, rowMapper, sessionId);
  }

  /** Elimina mensajes de una sesión.
   * @param sessionId identificador de la sesión
   */
  @Override
  public void deleteBySessionId(UUID sessionId) {
    String sql = "DELETE FROM llm.help_chat_messages WHERE session_id = ?";
    jdbc.update(sql, sessionId);
  }
}
