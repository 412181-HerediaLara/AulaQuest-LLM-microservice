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
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

class ModelInvocationFailoverSelectorTest {
  private final ModelCandidateChainPort chains = org.mockito.Mockito.mock(ModelCandidateChainPort.class);
  private final CandidateEligibilityService eligibility = org.mockito.Mockito.mock(CandidateEligibilityService.class);
  private final ModelInvocationPort adapter = org.mockito.Mockito.mock(ModelInvocationPort.class);
  private final ModelInvocationService service = ModelInvocationServiceTestFactory.create(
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
  void gatewayInvocationUsesEachSelectedCandidateProviderAndModel() {
    var candidates = List.of(
        candidate(0, "provider-a", UUID.randomUUID()),
        candidate(1, "provider-b", UUID.randomUUID()));
    arrange(candidates);
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(nextFailure()).thenReturn(answer("B"));

    assertThat(invoke().text()).isEqualTo("B");

    var calls = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter, times(2)).invoke(calls.capture());
    assertThat(calls.getAllValues())
        .extracting(call -> call.deployment().provider(), call -> call.deployment().modelId())
        .containsExactly(Tuple.tuple("provider-a", "model-A"), Tuple.tuple("provider-b", "model-B"));
  }

  @Test
  void successfulFailoverDoesNotRecordCandidateAAsChainExhausted() {
    var candidates = candidates(2);
    arrange(candidates);
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(nextFailure()).thenReturn(answer("B"));
    var logger = (Logger) LoggerFactory.getLogger(ModelInvocationService.class);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      assertThat(invoke().text()).isEqualTo("B");

      assertThat(appender.list).hasSize(1);
      assertThat(appender.list.getFirst().getFormattedMessage())
          .contains(candidates.getFirst().deployment().id().toString(), "provider=fake", "model=model-A",
              "progress=NEXT_CANDIDATE", "terminal=NONE")
          .doesNotContain("CANDIDATES_EXHAUSTED");
    } finally {
      logger.detachAppender(appender);
      appender.stop();
    }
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
  void allIneligibleCandidatesEndInControlledUnavailableWithoutGatewayInvocation() {
    var candidates = candidates(3);
    arrange(candidates);
    for (var candidate : candidates) {
      when(eligibility.isEligible(candidate)).thenReturn(false);
    }

    assertThatThrownBy(this::invoke).isInstanceOf(ProviderUnavailableException.class);

    verify(adapter, never()).invoke(any(ResolvedModelInvocation.class));
  }

  @Test
  void accessDeniedSkipsDependentCandidateAndUsesLaterIndependentCandidate() {
    UUID sharedCredential = UUID.randomUUID();
    var candidates = List.of(
        candidate(0, "provider-a", sharedCredential),
        candidate(1, "provider-a", UUID.randomUUID()),
        candidate(2, "provider-c", UUID.randomUUID()));
    arrange(candidates);
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(accessDeniedFailure()).thenReturn(answer("C"));

    assertThat(invoke().text()).isEqualTo("C");

    assertInvokedModels("model-A", "model-C");
  }

  @Test
  void accessDeniedWithoutAnIndependentCandidateEndsInControlledUnavailable() {
    UUID sharedCredential = UUID.randomUUID();
    var candidates = List.of(
        candidate(0, "provider-a", sharedCredential),
        candidate(1, "provider-a", UUID.randomUUID()),
        candidate(2, "provider-a", UUID.randomUUID()));
    arrange(candidates);
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenThrow(accessDeniedFailure());

    assertThatThrownBy(this::invoke).isInstanceOf(ProviderException.class);

    assertInvokedModels("model-A");
  }

  @Test
  void capacityLimitedFailureExplicitlyAdvancesToTheNextCandidate() {
    var candidates = candidates(2);
    arrange(candidates);
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(capacityFailure()).thenReturn(answer("B"));

    assertThat(invoke().text()).isEqualTo("B");

    assertInvokedModels("model-A", "model-B");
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
    return java.util.stream.IntStream.range(0, amount)
        .mapToObj(index -> candidate(index, "fake", UUID.randomUUID()))
        .toList();
  }

  private static ModelCandidateChainPort.ModelCandidate candidate(
      int index, String provider, UUID credentialId) {
    String suffix = String.valueOf((char) ('A' + index));
    return new ModelCandidateChainPort.ModelCandidate(index,
        new ModelDeploymentSummary(UUID.randomUUID(), provider, "model-" + suffix, "1", "ENABLED"),
        credentialId);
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

  private static ProviderException accessDeniedFailure() {
    return new ProviderException("PROVIDER_AUTHENTICATION_FAILED", "safe", null,
        ProviderFailure.http(401));
  }

  private static ProviderException capacityFailure() {
    return new ProviderException("PROVIDER_RATE_LIMITED", "safe", null,
        ProviderFailure.http(429));
  }

  private void assertInvokedModels(String... expected) {
    var captor = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter, times(expected.length)).invoke(captor.capture());
    assertThat(captor.getAllValues()).extracting(ResolvedModelInvocation::modelId)
        .containsExactly(expected);
  }

}
