package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import java.util.UUID;

/**
 * Resultado devuelto por el servicio de chat de ayuda.
 *
 * @param sessionId identificador de la sesión activa
 * @param guide guía con imágenes, o null si la respuesta no la lleva
 * @param reply texto de la respuesta generada
 */
public record HelpChatResult(UUID sessionId, String reply, HelpChatGuide guide) {
  /** Resultado sin guía.
   * @param sessionIdParam identificador de la sesión activa
   * @param replyParam texto de la respuesta generada
   */
  public HelpChatResult(UUID sessionIdParam, String replyParam) {
    this(sessionIdParam, replyParam, null);
  }
}
