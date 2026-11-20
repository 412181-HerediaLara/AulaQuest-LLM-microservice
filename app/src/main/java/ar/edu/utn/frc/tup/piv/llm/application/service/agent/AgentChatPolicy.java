package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.PolicyRouting;
import ar.edu.utn.frc.tup.piv.llm.configuration.CreditBalanceSettings;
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

  /** El modo cosmético permite responder sin admisión por saldo. */
  private final CreditBalanceSettings credits;

  /** @param assignmentsParam model assignments
   * @param keys teacher key routing
   * @param creditsParam modo de saldo vigente */
  public AgentChatPolicy(FunctionModelAssignmentPort assignmentsParam, PersonalKeyRouting keys,
      CreditBalanceSettings creditsParam) {
    assignments = assignmentsParam;
    resolver = new FunctionAvailabilityResolver(keys);
    credits = creditsParam;
  }

  /** @return si el saldo se proyecta sin bloqueos monetarios */
  public boolean usesCosmeticCredits() {
    return credits.cosmetic();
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
