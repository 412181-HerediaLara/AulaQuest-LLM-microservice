package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import java.util.UUID;

/**
 * Resultado devuelto por el servicio de chat de ayuda.
 *
 * @param sessionId identificador de la sesión activa
 * @param guide optional guide
 * @param reply texto de la respuesta generada
 */
public record HelpChatResult(UUID sessionId, String reply, HelpChatGuide guide) {
  /** Compatibility constructor.
   * @param sessionIdParam existing sessionId value
   * @param replyParam existing reply value
   */
  public HelpChatResult(UUID sessionIdParam, String replyParam) {
    this(sessionIdParam, replyParam, null);
  }
}
