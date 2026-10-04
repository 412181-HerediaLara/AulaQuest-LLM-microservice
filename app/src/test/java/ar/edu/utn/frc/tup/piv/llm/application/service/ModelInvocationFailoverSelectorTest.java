package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ModelInvocationFailoverSelectorTest {
  private final ModelCandidateChainPort chains = org.mockito.Mockito.mock(ModelCandidateChainPort.class);
  private final CandidateEligibilityService eligibility = org.mockito.Mockito.mock(CandidateEligibilityService.class);
  private final ModelInvocationPort adapter = org.mockito.Mockito.mock(ModelInvocationPort.class);
  private final ModelInvocationService service = new ModelInvocationService(
      org.mockito.Mockito.mock(FunctionModelConfigRepository.class),
      org.mockito.Mockito.mock(ModelDeploymentRepository.class), List.of(adapter),
      GatewayExecutor.disabled(), chains, eligibility);

  @Test
  void firstCandidateResponseFinishesWithoutTryingBackups() {
    var candidates = candidates(3);
    arrange(candidates);
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer("A"));

    assertThat(invoke().text()).isEqualTo("A");

    assertInvokedModels("model-A");
  }

  @Test
  void nextCandidateAdvancesFromAToB() {
    var candidates = candidates(3);
    arrange(candidates);
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(nextFailure()).thenReturn(answer("B"));

    assertThat(invoke().text()).isEqualTo("B");

    assertInvokedModels("model-A", "model-B");
  }

  @Test
  void nextCandidateTraversesAToBToC() {
    var candidates = candidates(3);
    arrange(candidates);
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(nextFailure()).thenThrow(nextFailure()).thenReturn(answer("C"));

    assertThat(invoke().text()).isEqualTo("C");

    assertInvokedModels("model-A", "model-B", "model-C");
  }

  @Test
  void exhaustionPreservesTheControlledTutorFailure() {
    var candidates = candidates(3);
    arrange(candidates);
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(nextFailure()).thenThrow(nextFailure()).thenThrow(nextFailure());

    assertThatThrownBy(this::invoke).hasMessage("Fallo al invocar el modelo de tutor");

    assertInvokedModels("model-A", "model-B", "model-C");
  }

  @Test
  void stopOnADoesNotTryBackups() {
    var candidates = candidates(3);
    arrange(candidates);
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenThrow(stopFailure());

    assertThatThrownBy(this::invoke).hasMessage("Fallo al invocar el modelo de tutor");

    assertInvokedModels("model-A");
  }

  @Test
  void stopOnBDoesNotTryC() {
    var candidates = candidates(3);
    arrange(candidates);
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(nextFailure()).thenThrow(stopFailure());

    assertThatThrownBy(this::invoke).hasMessage("Fallo al invocar el modelo de tutor");

    assertInvokedModels("model-A", "model-B");
  }

  @Test
  void ineligibleCandidateIsSkippedWithoutGatewayInvocation() {
    var candidates = candidates(3);
    arrange(candidates);
    when(eligibility.isEligible(candidates.get(1))).thenReturn(false);
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(nextFailure()).thenReturn(answer("C"));

    assertThat(invoke().text()).isEqualTo("C");

    assertInvokedModels("model-A", "model-C");
  }

  @Test
  void maximumCandidatesAndAttemptsPreventARepeatedDeployment() {
    var candidates = candidates(4);
    arrange(candidates);
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(nextFailure()).thenThrow(nextFailure()).thenThrow(nextFailure());

    assertThatThrownBy(this::invoke).hasMessage("Fallo al invocar el modelo de tutor");

    assertInvokedModels("model-A", "model-B", "model-C");
    verify(eligibility, never()).isEligible(candidates.get(3));
  }

  @Test
  void evaluatorStillUsesExactlyOneResolvedDeploymentAfterFailure() {
    UUID deploymentId = UUID.randomUUID();
    var configs = org.mockito.Mockito.mock(FunctionModelConfigRepository.class);
    var deployments = org.mockito.Mockito.mock(ModelDeploymentRepository.class);
    when(configs.find(ModelFunction.EVALUATOR))
        .thenReturn(java.util.Optional.of(new FunctionModelConfigRepository.Config(deploymentId, true)));
    when(deployments.byId(deploymentId)).thenReturn(java.util.Optional.of(
        new ModelDeploymentSummary(deploymentId, "fake", "evaluator", "1", "ENABLED")));
    var evaluator = new ModelInvocationService(configs, deployments, adapter, GatewayExecutor.disabled());
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenThrow(stopFailure());

    assertThatThrownBy(() -> evaluator.invoke(ModelFunction.EVALUATOR, "s", "u", Duration.ofSeconds(1)))
        .hasMessage("Fallo al invocar el modelo de evaluator");

    verify(adapter, times(1)).invoke(any(ResolvedModelInvocation.class));
    verifyNoCandidateChainInteraction();
  }

  private ModelInvocationResult invoke() {
    return service.invoke(ModelFunction.TUTOR, "system", "question", Duration.ofSeconds(1));
  }

  private void arrange(List<ModelCandidateChainPort.ModelCandidate> candidates) {
    when(chains.loadRuntime(ModelFunction.TUTOR))
        .thenReturn(new ModelCandidateChainPort.RuntimeChain(ModelFunction.TUTOR, true, candidates));
    for (var candidate : candidates) {
      when(eligibility.isEligible(candidate)).thenReturn(true);
    }
  }

  private static List<ModelCandidateChainPort.ModelCandidate> candidates(int amount) {
    return java.util.stream.IntStream.range(0, amount).mapToObj(index -> {
      String suffix = String.valueOf((char) ('A' + index));
      return new ModelCandidateChainPort.ModelCandidate(index,
          new ModelDeploymentSummary(UUID.randomUUID(), "fake", "model-" + suffix, "1", "ENABLED"),
          UUID.randomUUID());
    }).toList();
  }

  private static ModelInvocationResult answer(String text) {
    return new ModelInvocationResult(text, "fake", "model");
  }

  private static ProviderException nextFailure() {
    return new ProviderException("PROVIDER_INVOCATION_FAILED", "safe", null,
        ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
  }

  private static ProviderException stopFailure() {
    return new ProviderException("PROVIDER_INVOCATION_FAILED", "safe", null,
        ProviderFailure.of(ProviderFailureCategory.INVALID_REQUEST));
  }

  private void assertInvokedModels(String... expected) {
    var captor = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter, times(expected.length)).invoke(captor.capture());
    assertThat(captor.getAllValues()).extracting(ResolvedModelInvocation::modelId)
        .containsExactly(expected);
  }

  private void verifyNoCandidateChainInteraction() {
    verify(chains, never()).loadRuntime(ModelFunction.EVALUATOR);
  }
}
