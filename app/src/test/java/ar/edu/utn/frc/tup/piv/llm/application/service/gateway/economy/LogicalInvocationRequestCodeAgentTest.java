package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LogicalInvocationRequestCodeAgentTest {
  private final CallerIdentity actor = new CallerIdentity("practical-challenge-service", null, "req", "trace", false);
  private final AiCallAttribution attribution =
      new AiCallAttribution(AiCallDomain.ASSISTANT, UUID.randomUUID(), UUID.randomUUID());

  @Test
  void theAssistantStepCarriesThePhysicalFunctionAndTheAssistantNamespace() {
    for (var function : new ModelFunction[] {ModelFunction.TUTOR, ModelFunction.CODE_AGENT}) {
      var request = LogicalInvocationRequest.assistant(function, actor, attribution, UUID.randomUUID(),
          "a".repeat(64));

      assertThat(request.function()).isEqualTo(function);
      assertThat(request.key().operation()).isEqualTo("assistant.step");
    }
  }
}
