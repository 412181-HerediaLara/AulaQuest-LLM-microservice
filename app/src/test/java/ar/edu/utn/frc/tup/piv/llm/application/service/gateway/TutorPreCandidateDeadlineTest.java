package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationServiceTestFactory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.CandidateEligibilityService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TutorPreCandidateDeadlineTest {
  @Test
  void configurationCanExhaustDeadlineBeforeAnyProviderAttempt() {
    var ticker = new AtomicLong();
    var configs = mock(FunctionModelConfigRepository.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var adapter = mock(ModelInvocationPort.class);
    var chains = mock(ModelCandidateChainPort.class);
    var eligibility = mock(CandidateEligibilityService.class);
    var usage = new GatewayUsageLog();
    var policy = GatewayPolicy.disabled();
    var executor = new GatewayExecutor(policy, new GatewayBudget(), usage,
        new ProviderBreakers(policy), new GatewayProperties.Tutor(), ticker::get);
    UUID deploymentId = UUID.randomUUID();
    var candidate = new ModelCandidateChainPort.ModelCandidate(0,
        new ModelDeploymentSummary(deploymentId, "fake", "fake-tutor-valid", "1", "ENABLED"),
        UUID.randomUUID());
    when(chains.loadRuntime(ModelFunction.TUTOR)).thenAnswer(ignored -> {
      ticker.addAndGet(Duration.ofSeconds(1).toNanos());
      return new ModelCandidateChainPort.RuntimeChain(ModelFunction.TUTOR, true, List.of(candidate));
    });
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, List.of(adapter), executor, chains, eligibility);

    assertThatThrownBy(() -> service.invoke(ModelFunction.TUTOR, "system", "pregunta",
        Duration.ofSeconds(1))).isInstanceOf(ModelTimeoutException.class);
    verify(adapter, never()).invoke(any(ResolvedModelInvocation.class));
    var record = usage.recent(1).getFirst();
    assertThat(record.outcome()).isEqualTo(GatewayUsageLog.Outcome.TIMEOUT);
    assertThat(record.attempts()).isZero();
    assertThat(record.inputTokens()).isZero();
  }

  @Test
  void subMillisecondConfiguredTimeoutIsRejectedBeforeConfigurationLookup() {
    var configs = mock(FunctionModelConfigRepository.class);
    var service = ModelInvocationServiceTestFactory.create(configs, mock(ModelDeploymentRepository.class),
        mock(ModelInvocationPort.class));

    assertThatThrownBy(() -> service.invoke(ModelFunction.TUTOR, "system", "pregunta",
        Duration.ofNanos(999_999))).isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(configs);
  }

  @Test
  void openBreakerSkipsCandidateWithoutSpendingAttemptOrDeadline() {
    var ticker = new AtomicLong();
    var configs = mock(FunctionModelConfigRepository.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var adapter = mock(ModelInvocationPort.class);
    var chains = mock(ModelCandidateChainPort.class);
    var eligibility = mock(CandidateEligibilityService.class);
    var usage = new GatewayUsageLog();
    var policy = new GatewayPolicy(1, Duration.ZERO, 2, 50f, Duration.ofSeconds(1));
    var breakers = mock(ProviderBreakers.class);
    var firstBreaker = mock(CircuitBreaker.class);
    var secondBreaker = mock(CircuitBreaker.class);
    when(breakers.of("provider-a")).thenReturn(firstBreaker);
    when(breakers.of("provider-b")).thenReturn(secondBreaker);
    when(firstBreaker.tryAcquirePermission()).thenReturn(false);
    when(secondBreaker.tryAcquirePermission()).thenReturn(true);
    var executor = new GatewayExecutor(policy, new GatewayBudget(), usage, breakers,
        new GatewayProperties.Tutor(), ticker::get);
    var first = candidate(0, "provider-a", "model-a");
    var second = candidate(1, "provider-b", "model-b");
    when(chains.loadRuntime(ModelFunction.TUTOR))
        .thenReturn(new ModelCandidateChainPort.RuntimeChain(ModelFunction.TUTOR, true,
            List.of(first, second)));
    when(eligibility.isEligible(first)).thenReturn(true);
    when(eligibility.isEligible(second)).thenReturn(true);
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult("ok", "provider-b", "model-b"));
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, List.of(adapter), executor, chains, eligibility);

    assertThat(service.invoke(ModelFunction.TUTOR, "system", "pregunta", Duration.ofMillis(2500)).text())
        .isEqualTo("ok");

    var call = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter, times(1)).invoke(call.capture());
    assertThat(call.getValue().request().timeout()).isEqualTo(Duration.ofMillis(2500));
    assertThat(usage.recent(2)).extracting(GatewayUsageLog.CallRecord::outcome)
        .containsExactly(GatewayUsageLog.Outcome.BREAKER_OPEN, GatewayUsageLog.Outcome.OK);
    assertThat(usage.recent(2).getFirst().attempts()).isZero();
    verify(firstBreaker, never()).releasePermission();
    verify(secondBreaker).onSuccess(anyLong(), eq(java.util.concurrent.TimeUnit.MILLISECONDS));
  }

  @Test
  void nextCandidateReceivesOnlyTheRemainingGlobalDeadline() {
    var ticker = new AtomicLong();
    var configs = mock(FunctionModelConfigRepository.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var adapter = mock(ModelInvocationPort.class);
    var chains = mock(ModelCandidateChainPort.class);
    var eligibility = mock(CandidateEligibilityService.class);
    var executor = new GatewayExecutor(GatewayPolicy.disabled(), new GatewayBudget(), new GatewayUsageLog(),
        new ProviderBreakers(GatewayPolicy.disabled()), new GatewayProperties.Tutor(), ticker::get);
    var first = candidate(0, "provider-a", "model-a");
    var second = candidate(1, "provider-b", "model-b");
    when(chains.loadRuntime(ModelFunction.TUTOR))
        .thenReturn(new ModelCandidateChainPort.RuntimeChain(ModelFunction.TUTOR, true,
            List.of(first, second)));
    when(eligibility.isEligible(first)).thenReturn(true);
    when(eligibility.isEligible(second)).thenReturn(true);
    var timeouts = new ArrayList<Duration>();
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenAnswer(call -> {
      timeouts.add(call.getArgument(0, ResolvedModelInvocation.class).request().timeout());
      if (timeouts.size() == 1) {
        ticker.addAndGet(Duration.ofMillis(600).toNanos());
        throw new ProviderException("PROVIDER_INVOCATION_FAILED", "safe", null,
            ProviderFailure.http(503));
      }
      return new ModelInvocationResult("ok", "provider-b", "model-b");
    });
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, List.of(adapter), executor, chains, eligibility);

    assertThat(service.invoke(ModelFunction.TUTOR, "system", "pregunta", Duration.ofMillis(2500)).text())
        .isEqualTo("ok");

    assertThat(timeouts).containsExactly(Duration.ofMillis(2500), Duration.ofMillis(1900));
  }

  private static ModelCandidateChainPort.ModelCandidate candidate(int position, String provider, String model) {
    return new ModelCandidateChainPort.ModelCandidate(position,
        new ModelDeploymentSummary(UUID.randomUUID(), provider, model, "1", "ENABLED"), UUID.randomUUID());
  }
}
