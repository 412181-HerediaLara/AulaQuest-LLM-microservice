package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.PolicyRouting;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Checks the same policy as the gateway before admitting a chat economically. */
@Component
public final class AgentChatPolicy {
  /** Configuración de modelos. */
  private final FunctionModelAssignmentPort assignments;
  /** Resolución compartida de política y key. */
  private final FunctionAvailabilityResolver resolver;

  /** @param assignmentsParam model assignments
   * @param keys teacher key routing */
  public AgentChatPolicy(FunctionModelAssignmentPort assignmentsParam, PersonalKeyRouting keys) {
    assignments = assignmentsParam;
    resolver = new FunctionAvailabilityResolver(keys);
  }

  /** @param course course being served
   * @return whether the teacher key is the first generation source */
  public boolean personalFirst(UUID course) {
    var query = FunctionAvailabilityResolver.query(ModelFunction.AGENT, PersonalKeyUse.AGENT,
        () -> assignments.findConfiguration(ModelFunction.AGENT, course)
            .or(() -> assignments.findConfiguration(ModelFunction.AGENT)));
    return new PolicyRouting(resolver).decide(query).primary() == FunctionAvailabilityResolver.Source.PERSONAL;
  }
}
