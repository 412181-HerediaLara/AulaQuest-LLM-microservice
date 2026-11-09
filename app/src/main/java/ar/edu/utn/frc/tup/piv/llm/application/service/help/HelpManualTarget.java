package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import java.util.UUID;

/**
 * Destino de un manual: audiencia, alcance y organización.
 *
 * @param audience audiencia destinataria
 * @param scope alcance del manual
 * @param organizationId organización (null si es de plataforma)
 */
public record HelpManualTarget(HelpAudience audience, HelpScope scope, UUID organizationId) {
}
