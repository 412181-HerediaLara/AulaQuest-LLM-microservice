package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ModelInvocationEvaluatorSingleDeploymentTest {
  @Test
  void failureDoesNotSelectOrInvokeASecondDeployment() {
    UUID deploymentId = UUID.randomUUID();
    var configs = mock(FunctionModelConfigRepository.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var adapter = mock(ModelInvocationPort.class);
    var chains = mock(ModelCandidateChainPort.class);
    var eligibility = mock(CandidateEligibilityService.class);
    when(configs.findConfiguration(ModelFunction.EVALUATOR))
        .thenReturn(Optional.of(new FunctionModelConfiguration(deploymentId, true)));
    when(deployments.byId(deploymentId)).thenReturn(Optional.of(
        new ModelDeploymentSummary(deploymentId, "fake", "evaluator", "1", "ENABLED")));
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenThrow(failure());
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, java.util.List.of(adapter),
        GatewayExecutor.disabled(), chains, eligibility);

    assertThatThrownBy(() -> service.invoke(ModelFunction.EVALUATOR, "system", "input", Duration.ofSeconds(1)))
        .hasMessage("Fallo al invocar el modelo de evaluator");

    verify(deployments, times(1)).byId(deploymentId);
    verify(adapter, times(1)).invoke(any(ResolvedModelInvocation.class));
    verify(chains, never()).loadRuntime(eq(ModelFunction.EVALUATOR));
    verify(eligibility, never()).isEligible(any());
  }

  private static ProviderException failure() {
    return new ProviderException("PROVIDER_INVOCATION_FAILED", "safe", null,
        ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
  }
}
