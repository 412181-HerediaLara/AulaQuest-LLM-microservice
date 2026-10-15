package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationServiceTestFactory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RoutingAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.CandidateEligibilityService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ModelInvocationRecoverySelectorTest {
  private static final Duration OPEN_WAIT = Duration.ofMinutes(1);

  @Test
  void openPrincipalSkipsInferenceAndUsesBackup() {
    var fixture = fixture();
    fixture.openPrincipal();
    when(fixture.adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer("B"));

    assertThat(fixture.invoke().text()).isEqualTo("B");

    verify(fixture.adapter).invoke(fixture.callFor("model-B"));
    verify(fixture.adapter, never()).invoke(fixture.callFor("model-A"));
    var captured = ArgumentCaptor.forClass(RoutingAuditEvent.class);
    verify(fixture.audit, timeout(1000)).record(captured.capture());
    assertThat(captured.getValue().attempts().getFirst().result())
        .isEqualTo(RoutingAuditEvent.Result.SKIPPED);
    assertThat(captured.getValue().attempts().getFirst().failure().failureCategory()).isNull();
    assertThat(captured.getValue().summary().returnToPrimary()).isFalse();
  }

  @Test
  void normalPrimarySuccessIsNotARecoveryReturn() {
    var fixture = fixture();
    when(fixture.adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer("A"));

    fixture.invoke();

    var captured = ArgumentCaptor.forClass(RoutingAuditEvent.class);
    verify(fixture.audit, timeout(1000)).record(captured.capture());
    assertThat(captured.getValue().summary().returnToPrimary()).isFalse();
  }

  @Test
  void realOperationAfterOpenWindowProbesPrincipalAndClosesBreakerOnSuccess() {
    var fixture = fixture();
    fixture.openPrincipal();
    fixture.advancePastOpenWindow();
    when(fixture.adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer("A"));

    assertThat(fixture.invoke().text()).isEqualTo("A");
    assertThat(fixture.principalBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

    assertThat(fixture.invoke().text()).isEqualTo("A");
    verify(fixture.adapter, never()).invoke(fixture.callFor("model-B"));
  }

  @Test
  void onlySuccessfulHalfOpenProbeMarksReturnToPrimary() {
    var fixture = fixture();
    fixture.openPrincipal();
    fixture.advancePastOpenWindow();
    when(fixture.adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer("A"));

    fixture.invoke();

    var captured = ArgumentCaptor.forClass(RoutingAuditEvent.class);
    verify(fixture.audit, timeout(1000)).record(captured.capture());
    assertThat(captured.getValue().summary().returnToPrimary()).isTrue();
    assertThat(captured.getValue().attempts().getFirst().target().priority()).isZero();
  }

  @Test
  void failedRecoveryProbeReopensPrincipalAndContinuesWithBackupWithoutPolling() {
    var fixture = fixture();
    fixture.openPrincipal();
    fixture.advancePastOpenWindow();
    when(fixture.adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(providerFailure()).thenReturn(answer("B"));

    assertThat(fixture.invoke().text()).isEqualTo("B");
    assertThat(fixture.principalBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

    assertThat(fixture.invoke().text()).isEqualTo("B");
    verify(fixture.adapter, times(1)).invoke(fixture.callFor("model-A"));
  }

  @Test
  void enteringHalfOpenDoesNotInvokeProviderUntilARealOperationArrives() {
    var fixture = fixture();
    fixture.openPrincipal();
    fixture.advancePastOpenWindow();

    assertThat(fixture.principalBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
    verify(fixture.adapter, never()).invoke(any(ResolvedModelInvocation.class));
  }

  @Test
  void deploymentsOfTheSameProviderShareOneBreaker() {
    var breakers = new ProviderBreakers(policy());
    var first = breakers.of("provider-a");
    var second = breakers.of("provider-a");

    first.transitionToOpenState();

    assertThat(second).isSameAs(first);
    assertThat(first.getCircuitBreakerConfig().getPermittedNumberOfCallsInHalfOpenState()).isOne();
    assertThat(first.getCircuitBreakerConfig().getMaxWaitDurationInHalfOpenState()).isEqualTo(OPEN_WAIT);
  }

  private static Fixture fixture() {
    var breakers = new ProviderBreakers(policy());
    var executor = new GatewayExecutor(policy(), new GatewayBudget(), new GatewayUsageLog(), breakers,
        new GatewayProperties.Tutor(), () -> 0L);
    var chains = org.mockito.Mockito.mock(ModelCandidateChainPort.class);
    var eligibility = org.mockito.Mockito.mock(CandidateEligibilityService.class);
    var adapter = org.mockito.Mockito.mock(ModelInvocationPort.class);
    var audit = org.mockito.Mockito.mock(RoutingAuditPort.class);
    var candidates = List.of(candidate(0, "provider-a"), candidate(1, "provider-b"));
    when(chains.loadRuntime(ModelFunction.TUTOR)).thenReturn(
        new ModelCandidateChainPort.RuntimeChain(ModelFunction.TUTOR, true, candidates));
    for (var candidate : candidates) {
      when(eligibility.isEligible(candidate)).thenReturn(true);
    }
    var service = ModelInvocationServiceTestFactory.create(org.mockito.Mockito.mock(FunctionModelConfigRepository.class),
        org.mockito.Mockito.mock(ModelDeploymentRepository.class), List.of(adapter), executor,
        new TutorRoutingDependencies(chains, eligibility,
            new RoutingObservability(audit, new RoutingMetrics(null))));
    return new Fixture(breakers.of("provider-a"), adapter, service, audit);
  }

  private static GatewayPolicy policy() {
    return new GatewayPolicy(1, Duration.ZERO, 1, 50f, OPEN_WAIT);
  }

  private static ModelCandidateChainPort.ModelCandidate candidate(int priority, String provider) {
    String suffix = priority == 0 ? "A" : "B";
    return new ModelCandidateChainPort.ModelCandidate(priority,
        new ModelDeploymentSummary(UUID.randomUUID(), provider, "model-" + suffix, "1", "ENABLED"),
        UUID.randomUUID());
  }

  private static ModelInvocationResult answer(String text) {
    return new ModelInvocationResult(text, "fake", "model");
  }

  private static ProviderException providerFailure() {
    return new ProviderException("PROVIDER_INVOCATION_FAILED", "safe", null,
        ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
  }

  private record Fixture(CircuitBreaker principalBreaker, ModelInvocationPort adapter,
      ModelInvocationService service, RoutingAuditPort audit) {
    private void openPrincipal() {
      principalBreaker.transitionToOpenState();
    }

    private void advancePastOpenWindow() {
      principalBreaker.transitionToHalfOpenState();
    }

    private ModelInvocationResult invoke() {
      return service.invokeWithActor(ModelFunction.TUTOR, "system", "question", Duration.ofSeconds(1),
          new CallerIdentity("chat-service", UUID.randomUUID(), "ABC", null));
    }

    private ResolvedModelInvocation callFor(String model) {
      return org.mockito.ArgumentMatchers.argThat(call -> model.equals(call.modelId()));
    }
  }
}
