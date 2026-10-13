package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CandidateEligibilityService;
import org.springframework.stereotype.Component;

/** Dependencias propias del recorrido TUTOR.
 * @param chains cadena administrativa
 * @param eligibility revalidación del candidato
 * @param observability auditoría y métricas */
@Component
public record TutorRoutingDependencies(ModelCandidateChainPort chains,
    CandidateEligibilityService eligibility, RoutingObservability observability) { }
