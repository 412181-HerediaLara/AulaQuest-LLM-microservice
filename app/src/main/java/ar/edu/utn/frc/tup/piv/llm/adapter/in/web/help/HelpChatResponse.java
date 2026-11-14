package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;

/**
 * Payload de respuesta del chatbot de ayuda.
 *
 * @param sessionId identificador de la sesión activa
 * @param guide optional guide
 * @param reply texto de la respuesta generada
 */
public record HelpChatResponse(
    @JsonProperty("session_id") UUID sessionId,
    String reply,
    @JsonInclude(JsonInclude.Include.NON_NULL) HelpChatGuideResponse guide) {
  /** Compatibility constructor.
   * @param sessionIdParam existing sessionId value
   * @param replyParam existing reply value
   */
  public HelpChatResponse(UUID sessionIdParam, String replyParam) {
    this(sessionIdParam, replyParam, null);
  }
}
