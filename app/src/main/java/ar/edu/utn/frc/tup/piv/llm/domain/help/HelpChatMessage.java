package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

// Mensaje de una sesión de chat de ayuda. role es "user" o "assistant".
public record HelpChatMessage(
    UUID id,
    UUID sessionId,
    String role,
    String content,
    Instant createdAt) {

  /** Rol del usuario en el chat. */
  public static final String ROLE_USER = "user";
  /** Rol del asistente en el chat. */
  public static final String ROLE_ASSISTANT = "assistant";

  /**
   * Valida invariantes defensivas del mensaje.
   */
  public HelpChatMessage {
    Objects.requireNonNull(sessionId, "sessionId es obligatorio");
    Objects.requireNonNull(role, "role es obligatorio");
    Objects.requireNonNull(content, "content es obligatorio");
    if (!ROLE_USER.equalsIgnoreCase(role) && !ROLE_ASSISTANT.equalsIgnoreCase(role)) {
      throw new IllegalArgumentException("role debe ser 'user' o 'assistant'");
    }
  }

  /**
   * Construye un mensaje emitido por el usuario.
   *
   * @param sessionId sesión asociada
   * @param content texto de la consulta
   * @return nuevo mensaje de usuario
   */
  public static HelpChatMessage user(UUID sessionId, String content) {
    return new HelpChatMessage(UUID.randomUUID(), sessionId, ROLE_USER, content, Instant.now());
  }

  /**
   * Construye un mensaje emitido por el asistente.
   *
   * @param sessionId sesión asociada
   * @param content texto de la respuesta
   * @return nuevo mensaje de asistente
   */
  public static HelpChatMessage assistant(UUID sessionId, String content) {
    return new HelpChatMessage(UUID.randomUUID(), sessionId, ROLE_ASSISTANT, content, Instant.now());
  }
}
