package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.RuntimeChain;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingObservability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorRoutingDependencies;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Un despliegue del catálogo de Codex nunca es candidato del sistema. */
class ByokCodexSystemPickTest {
  private static final UUID CODEX_DEPLOYMENT = UUID.randomUUID();
  private static final UUID SYSTEM_DEPLOYMENT = UUID.randomUUID();
  private static final UUID SYSTEM_CREDENTIAL = UUID.randomUUID();

  private final ModelCandidateChainPort chains = mock(ModelCandidateChainPort.class);
  private final CandidateEligibilityService eligibility = mock(CandidateEligibilityService.class);
  private final RoutingObservability observability = mock(RoutingObservability.class);
  private final ModelDeploymentPort deployments = mock(ModelDeploymentPort.class);
  private final SystemCandidatePicker picker = new SystemCandidatePicker(
      Optional.of(new TutorRoutingDependencies(chains, eligibility, observability)),
      new CourseKeyRouting(mock(FunctionModelAssignmentPort.class), deployments, Optional.empty(),
          Optional.empty()));

  @Test
  void skipsTheCodexCatalogDeploymentAndPicksTheSystemCandidate() {
    ModelCandidate codex = new ModelCandidate(0, new ModelDeploymentSummary(CODEX_DEPLOYMENT,
        "chatgpt-codex", "gpt-5.6-luna", "gpt-5.6-luna", "ENABLED"), null);
    ModelCandidate system = new ModelCandidate(0, new ModelDeploymentSummary(SYSTEM_DEPLOYMENT,
        "openai", "gpt-4.1", "gpt-4.1", "ENABLED"), SYSTEM_CREDENTIAL);
    when(chains.loadRuntime(ModelFunction.TUTOR)).thenReturn(new RuntimeChain(ModelFunction.TUTOR, true,
        List.of(codex, system)));
    when(eligibility.isEligible(system)).thenReturn(true);

    var availability = mock(FunctionAvailabilityResolver.class);
    when(availability.organization(any())).thenReturn(mock(FunctionAvailabilityResolver.Decision.class));

    var picked = picker.pick(ModelFunction.TUTOR, availability);

    assertThat(picked).map(ModelInvocationService.SystemPick::deploymentId).contains(SYSTEM_DEPLOYMENT);
  }
}
