package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import java.util.UUID;

/**
 * Quién chatea: organización, usuario y audiencia.
 *
 * @param organizationId organización de la request
 * @param userId usuario autenticado
 * @param audience audiencia derivada de los permisos
 */
public record HelpChatCaller(UUID organizationId, UUID userId, HelpAudience audience) {
}
