package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RoutingAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingObservability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingAuditTrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorRoutingDependencies;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Action;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ModelInvocationRoutingAuditTest {
  private final ModelCandidateChainPort chains = mock(ModelCandidateChainPort.class);
  private final CandidateEligibilityService eligibility = mock(CandidateEligibilityService.class);
  private final ModelInvocationPort adapter = mock(ModelInvocationPort.class);
  private final RoutingAuditPort audit = mock(RoutingAuditPort.class);
  private final CallerIdentity actor = new CallerIdentity("chat-service", UUID.randomUUID(), "ABC", null);
  private final ModelInvocationService service = ModelInvocationServiceTestFactory.create(
      mock(FunctionModelConfigRepository.class), mock(ModelDeploymentRepository.class),
      List.of(adapter), GatewayExecutor.disabled(),
      new TutorRoutingDependencies(chains, eligibility,
          new RoutingObservability(audit, new RoutingMetrics(null))));

  @Test
  void failedPrimaryAndSuccessfulBackupHaveOneCorrelatedHistory() {
    var candidates = candidates(2);
    arrange(candidates);
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(failure(ProviderFailureCategory.PROVIDER_FAILURE))
        .thenReturn(new ModelInvocationResult("private reply", "fake", "model-B"));

    assertThat(invoke().text()).isEqualTo("private reply");

    RoutingAuditEvent event = recorded();
    assertThat(event.actor().requestId()).isEqualTo("ABC");
    assertThat(event.summary().outcome()).isEqualTo(RoutingAuditEvent.Outcome.SUCCESS);
    assertThat(event.summary().finalDeploymentId()).isEqualTo(candidates.get(1).deployment().id());
    assertThat(event.summary().durationMs()).isGreaterThanOrEqualTo(0);
    assertThat(event.attempts()).extracting(RoutingAuditEvent.Attempt::result)
        .containsExactly(RoutingAuditEvent.Result.FAILED, RoutingAuditEvent.Result.SUCCESS);
    assertThat(event.attempts().getFirst().failure().failureCategory())
        .isEqualTo(ProviderFailureCategory.PROVIDER_FAILURE);
    assertThat(event.attempts().getFirst().failure().decision()).isEqualTo(Action.NEXT_CANDIDATE);
  }

  @Test
  void allFailedCandidatesProduceExhaustion() {
    arrange(candidates(2));
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(failure(ProviderFailureCategory.PROVIDER_FAILURE));

    assertThatThrownBy(this::invoke).isInstanceOf(RuntimeException.class);

    assertThat(recorded().summary().outcome()).isEqualTo(RoutingAuditEvent.Outcome.EXHAUSTED);
    assertThat(recorded().attempts()).hasSize(2);
  }

  @Test
  void stopDoesNotContinue() {
    arrange(candidates(2));
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(failure(ProviderFailureCategory.INVALID_REQUEST));

    assertThatThrownBy(this::invoke).isInstanceOf(RuntimeException.class);

    assertThat(recorded().summary().outcome()).isEqualTo(RoutingAuditEvent.Outcome.STOPPED);
    assertThat(recorded().attempts()).hasSize(1);
    assertThat(recorded().attempts().getFirst().failure().decision()).isEqualTo(Action.STOP);
  }

  @Test
  void ineligibleCandidateIsSkippedWithoutInventedFailure() {
    var candidates = candidates(2);
    arrange(candidates);
    when(eligibility.isEligible(candidates.getFirst())).thenReturn(false);
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult("ok", "fake", "model-B"));

    invoke();

    var skipped = recorded().attempts().getFirst();
    assertThat(skipped.result()).isEqualTo(RoutingAuditEvent.Result.SKIPPED);
    assertThat(skipped.failure()).isNull();
  }

  @Test
  void auditFailureDoesNotReplaceValidResponse() {
    arrange(candidates(1));
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult("ok", "fake", "model-A"));
    org.mockito.Mockito.doThrow(new IllegalStateException("private diagnostic"))
        .when(audit).record(any(RoutingAuditEvent.class));

    assertThat(invoke().text()).isEqualTo("ok");
  }

  @Test
  void slowDurableAuditDoesNotDelayTutorResult() throws Exception {
    arrange(candidates(1));
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult("ok", "fake", "model-A"));
    var auditStarted = new CountDownLatch(1);
    var releaseAudit = new CountDownLatch(1);
    var auditFinished = new CountDownLatch(1);
    org.mockito.Mockito.doAnswer(ignored -> {
      auditStarted.countDown();
      releaseAudit.await();
      auditFinished.countDown();
      return null;
    }).when(audit).record(any(RoutingAuditEvent.class));
    var invocation = new FutureTask<>(this::invoke);
    Thread worker = Thread.startVirtualThread(invocation);

    assertThat(auditStarted.await(1, TimeUnit.SECONDS)).isTrue();
    worker.join(TimeUnit.SECONDS.toMillis(1));
    assertThat(worker.isAlive()).isFalse();
    assertThat(invocation.get().text()).isEqualTo("ok");
    releaseAudit.countDown();
    assertThat(auditFinished.await(1, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void saturatedAuditCapacityDropsTheNextEventWithoutBlockingTutor() throws Exception {
    var limitedAudit = mock(RoutingAuditPort.class);
    var observability = new RoutingObservability(limitedAudit, new RoutingMetrics(null), 1);
    var auditStarted = new CountDownLatch(1);
    var releaseAudit = new CountDownLatch(1);
    org.mockito.Mockito.doAnswer(ignored -> {
      auditStarted.countDown();
      releaseAudit.await();
      return null;
    }).when(limitedAudit).record(any(RoutingAuditEvent.class));

    observability.record(new RoutingAuditTrail(), actor);
    assertThat(auditStarted.await(1, TimeUnit.SECONDS)).isTrue();
    observability.record(new RoutingAuditTrail(), actor);

    verify(limitedAudit, timeout(100)).record(any(RoutingAuditEvent.class));
    verify(limitedAudit, times(1)).record(any(RoutingAuditEvent.class));
    releaseAudit.countDown();
  }

  private void arrange(List<ModelCandidateChainPort.ModelCandidate> candidates) {
    when(chains.loadRuntime(ModelFunction.TUTOR)).thenReturn(
        new ModelCandidateChainPort.RuntimeChain(ModelFunction.TUTOR, true, candidates));
    when(eligibility.isEligible(any(ModelCandidateChainPort.ModelCandidate.class))).thenReturn(true);
  }

  private ModelInvocationResult invoke() {
    return service.invokeWithActor(ModelFunction.TUTOR, "private prompt", "private question",
        Duration.ofSeconds(1), actor);
  }

  private RoutingAuditEvent recorded() {
    var captured = ArgumentCaptor.forClass(RoutingAuditEvent.class);
    verify(audit, timeout(1000)).record(captured.capture());
    return captured.getValue();
  }

  private static List<ModelCandidateChainPort.ModelCandidate> candidates(int count) {
    return java.util.stream.IntStream.range(0, count).mapToObj(index ->
        new ModelCandidateChainPort.ModelCandidate(index,
            new ModelDeploymentSummary(UUID.randomUUID(), "fake", "model-" + index,
                "1", "ENABLED"), UUID.randomUUID())).toList();
  }

  private static ProviderException failure(ProviderFailureCategory category) {
    return new ProviderException("PROVIDER_INVOCATION_FAILED", "private diagnostic", null,
        ProviderFailure.of(category));
  }
}
