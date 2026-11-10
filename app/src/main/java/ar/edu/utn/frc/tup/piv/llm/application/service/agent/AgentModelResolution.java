package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** El agente usa su propia función cuando tiene una fila de configuración
 * habilitada (del curso o global); si no, hereda la función del Tutor. */
@Service
public class AgentModelResolution implements AgentModelSelection {
  /** Asignaciones por función y por curso. */
  private final FunctionModelAssignmentPort assignments;

  /** @param assignmentsParam asignaciones por función y por curso */
  public AgentModelResolution(FunctionModelAssignmentPort assignmentsParam) {
    this.assignments = assignmentsParam;
  }

  /** {@inheritDoc} */
  @Override
  public ModelFunction functionFor(UUID courseCohortId) {
    // Una fila deshabilitada no es un modelo propio: el agente sigue con
    // el Tutor.
    return FunctionAvailabilityResolver.ORGANIZATION_ONLY.organization(FunctionAvailabilityResolver.query(
        ModelFunction.AGENT, null, () -> assignments.findConfiguration(ModelFunction.AGENT, courseCohortId)))
        .unavailable() ? ModelFunction.TUTOR : ModelFunction.AGENT;
  }
}
