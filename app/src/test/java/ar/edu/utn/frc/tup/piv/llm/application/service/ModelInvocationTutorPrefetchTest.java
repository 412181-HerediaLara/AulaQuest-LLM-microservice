package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialPrefetchPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingObservability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorRoutingDependencies;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** HU 10088: la key del principal del tutor se precarga antes de que corra el plazo. */
class ModelInvocationTutorPrefetchTest {
  private final ModelCandidateChainPort chains = mock(ModelCandidateChainPort.class);
  private final CredentialPrefetchPort prefetch = mock(CredentialPrefetchPort.class);
  private final ModelInvocationPort adapter = mock(ModelInvocationPort.class);
  private final ModelInvocationService service = new ModelInvocationService(
      mock(FunctionModelAssignmentPort.class), mock(ModelDeploymentPort.class), List.of(adapter),
      GatewayExecutor.disabled(),
      Optional.of(new TutorRoutingDependencies(chains, mock(CandidateEligibilityService.class),
          mock(RoutingObservability.class), prefetch)),
      Optional.empty());

  private static ModelCandidateChainPort.RuntimeChain chain(UUID key) {
    return new ModelCandidateChainPort.RuntimeChain(ModelFunction.TUTOR, true, List.of(
        new ModelCandidateChainPort.ModelCandidate(0,
            new ModelDeploymentSummary(UUID.randomUUID(), "openai-compatible", "gpt-oss-120b", "1", "ENABLED"), key)));
  }

  private void askTheTutor() {
    try {
      service.invokeWithActor(ModelFunction.TUTOR, "system", "pregunta", Duration.ofMillis(200),
          new CallerIdentity("chat-service", UUID.randomUUID(), "req", null));
    } catch (RuntimeException expected) {
      // La invocación en sí no importa acá: los dobles no responden.
    }
  }

  @Test
  void theKeyOfTheCoursePrincipalIsPrefetchedBeforeTheDeadline() {
    UUID course = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    when(chains.loadRuntime(ModelFunction.TUTOR, course)).thenReturn(chain(key));

    AiCallScope.with(new AiCallAttribution(AiCallDomain.TUTOR, course, null), () -> {
      askTheTutor();
      return null;
    });

    verify(prefetch).prefetch(key);
  }

  @Test
  void withoutACourseThePlatformPrincipalIsPrefetched() {
    UUID key = UUID.randomUUID();
    when(chains.loadRuntime(ModelFunction.TUTOR)).thenReturn(chain(key));

    askTheTutor();

    verify(prefetch).prefetch(key);
  }

  @Test
  void withoutATutorChainThereIsNothingToPrefetch() {
    when(chains.loadRuntime(ModelFunction.TUTOR)).thenThrow(new IllegalStateException("sin modelo"));

    askTheTutor();

    verifyNoInteractions(prefetch);
    verifyNoInteractions(adapter);
    org.mockito.Mockito.verify(chains, org.mockito.Mockito.atLeastOnce()).loadRuntime(any());
  }
}
