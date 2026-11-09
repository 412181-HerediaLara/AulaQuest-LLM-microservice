package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import java.util.UUID;

/**
 * Resultado devuelto por el servicio de chat de ayuda.
 *
 * @param sessionId identificador de la sesión activa
 * @param reply texto de la respuesta generada
 */
public record HelpChatResult(UUID sessionId, String reply) {
}
