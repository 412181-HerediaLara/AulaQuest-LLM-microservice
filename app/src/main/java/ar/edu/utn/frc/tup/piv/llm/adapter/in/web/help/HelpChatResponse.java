package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;

/**
 * Payload de respuesta del chatbot de ayuda.
 *
 * @param sessionId identificador de la sesión activa
 * @param guide guía con imágenes; se omite si la respuesta no la lleva
 * @param reply texto de la respuesta generada
 */
public record HelpChatResponse(
    @JsonProperty("session_id") UUID sessionId,
    String reply,
    @JsonInclude(JsonInclude.Include.NON_NULL) HelpChatGuideResponse guide) {
  /** Respuesta sin guía.
   * @param sessionIdParam identificador de la sesión activa
   * @param replyParam texto de la respuesta generada
   */
  public HelpChatResponse(UUID sessionIdParam, String replyParam) {
    this(sessionIdParam, replyParam, null);
  }
}
