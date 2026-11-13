package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import java.time.Instant;

/**
 * Manual vigente del que salen las guías.
 *
 * @param audience audiencia del manual
 * @param version versión del manual
 * @param activatedAt instante en que se activó
 */
public record HelpManualInfo(HelpAudience audience, int version, Instant activatedAt) {
}
