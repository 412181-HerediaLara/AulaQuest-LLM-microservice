package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** El agente usa su propia función cuando tiene una fila de configuración
 * (del curso o global); si no, hereda la función del Tutor. */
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
    return assignments.findConfiguration(ModelFunction.AGENT, courseCohortId).isPresent()
        ? ModelFunction.AGENT : ModelFunction.TUTOR;
  }
}
