package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/**
 * Payload de respuesta del chatbot de ayuda.
 *
 * @param sessionId identificador de la sesión activa
 * @param reply texto de la respuesta generada
 */
public record HelpChatResponse(
    @JsonProperty("session_id") UUID sessionId,
    String reply) {
}
