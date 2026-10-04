package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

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
    var service = new ModelInvocationService(configs, deployments, List.of(adapter), executor, chains, eligibility);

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
    var service = new ModelInvocationService(configs, mock(ModelDeploymentRepository.class),
        mock(ModelInvocationPort.class));

    assertThatThrownBy(() -> service.invoke(ModelFunction.TUTOR, "system", "pregunta",
        Duration.ofNanos(999_999))).isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(configs);
  }
}
