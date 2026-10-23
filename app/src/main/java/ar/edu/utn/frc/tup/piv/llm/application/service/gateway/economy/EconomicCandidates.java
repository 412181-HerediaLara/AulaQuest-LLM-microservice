package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialEconomicAvailability;
import org.springframework.stereotype.Component;

/** @param chains cadena administrativa
 * @param availability disponibilidad de la revisión efectiva
 * @param providers motor instalado y naturaleza local de su cómputo */
@Component
public record EconomicCandidates(ModelCandidateChainPort chains, CredentialEconomicAvailability availability,
    ProviderAvailabilityPort providers) { }
