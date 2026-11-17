package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import org.springframework.stereotype.Component;

/** Puertos para consultar la disponibilidad de modelos por función.
 * @param configs asignaciones planas
 * @param chains cadenas de candidatos
 * @param organizations contexto de organización */
@Component
public record FunctionPolicyAvailabilityPorts(FunctionModelAssignmentPort configs, ModelCandidateChainPort chains,
    OrganizationScopeContext organizations) { }
