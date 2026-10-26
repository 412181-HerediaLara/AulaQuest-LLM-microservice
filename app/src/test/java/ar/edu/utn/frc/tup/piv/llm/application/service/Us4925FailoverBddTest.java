package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RoutingAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingObservability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorRoutingDependencies;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.support.ScriptedModelInvocationPort;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** BDD reproducible de US #4925: doble secuencial, selector, auditoría y contrato controlado. */
class Us4925FailoverBddTest {
  private static final Duration BDD_TIMEOUT = Duration.ofSeconds(30);

  @Test
  void scenarioDirectSuccessUsesOnlyPrimaryAndRecordsOneAttempt() {
    var fixture = tutorFixture(3, new ScriptedModelInvocationPort().thenReturn("A"));

    assertThat(fixture.invokeTutor().text()).isEqualTo("A");

    fixture.assertModels("model-A");
    assertThat(fixture.adapter.pendingSteps()).isZero();
    assertThat(fixture.audit()).extracting(RoutingAuditEvent::summary)
        .extracting(RoutingAuditEvent.Summary::finalDeploymentId)
        .isEqualTo(fixture.candidates.getFirst().deployment().id());
  }

  @Test
  void scenarioOneEnabledFailureUsesBackupInOrderAndPreservesOneAuditTrail() {
    var fixture = tutorFixture(3, new ScriptedModelInvocationPort()
        .thenThrow(failure(ProviderFailureCategory.CAPACITY_LIMITED)).thenReturn("B"));

    assertThat(fixture.invokeTutor().text()).isEqualTo("B");

    fixture.assertModels("model-A", "model-B");
    assertThat(fixture.audit().attempts()).extracting(RoutingAuditEvent.Attempt::result)
        .containsExactly(RoutingAuditEvent.Result.FAILED, RoutingAuditEvent.Result.SUCCESS);
    assertThat(fixture.audit().summary().finalDeploymentId())
        .isEqualTo(fixture.candidates.get(1).deployment().id());
  }

  @Test
  void scenarioTwoEnabledFailuresReachCAndKeepOrderedTrace() {
    var fixture = tutorFixture(3, new ScriptedModelInvocationPort()
        .thenFail(2, failure(ProviderFailureCategory.PROVIDER_FAILURE)).thenReturn("C"));

    assertThat(fixture.invokeTutor().text()).isEqualTo("C");

    fixture.assertModels("model-A", "model-B", "model-C");
    assertThat(fixture.audit().attempts()).extracting(attempt -> attempt.target().priority())
        .containsExactly(0, 1, 2);
    assertThat(fixture.audit().summary().outcome()).isEqualTo(RoutingAuditEvent.Outcome.SUCCESS);
  }

  @Test
  void scenarioAllCandidatesFailEndsControlledWithoutDuplicateInvocation() {
    var fixture = tutorFixture(3, new ScriptedModelInvocationPort()
        .thenFail(3, failure(ProviderFailureCategory.TIMEOUT)));

    assertThatThrownBy(fixture::invokeTutor).hasMessage("Fallo al invocar el modelo de tutor");

    fixture.assertModels("model-A", "model-B", "model-C");
    assertThat(fixture.audit().summary().outcome()).isEqualTo(RoutingAuditEvent.Outcome.EXHAUSTED);
    assertThat(fixture.audit().attempts()).hasSize(3);
  }

  @Test
  void scenarioEvaluatorFailureNeverLoadsOrUsesTutorCandidates() {
    UUID deployment = UUID.randomUUID();
    var configs = mock(FunctionModelConfigRepository.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var chains = mock(ModelCandidateChainPort.class);
    var eligibility = mock(CandidateEligibilityService.class);
    var adapter = new ScriptedModelInvocationPort().thenThrow(failure(ProviderFailureCategory.PROVIDER_FAILURE));
    when(configs.findConfiguration(ModelFunction.EVALUATOR)).thenReturn(java.util.Optional.of(
        new FunctionModelConfiguration(deployment, true)));
    when(deployments.byId(deployment)).thenReturn(java.util.Optional.of(new ModelDeploymentSummary(
        deployment, "evaluator-provider", "evaluator-A", "1", "ENABLED")));
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, List.of(adapter),
        GatewayExecutor.disabled(), chains, eligibility);

    assertThatThrownBy(() -> service.invoke(ModelFunction.EVALUATOR, "system", "input", Duration.ofSeconds(1)))
        .hasMessage("Fallo al invocar el modelo de evaluator");

    assertThat(adapter.invocations()).hasSize(1);
    verify(chains, never()).loadRuntime(ModelFunction.EVALUATOR);
    verify(eligibility, never()).isEligible(any());
  }

  private static Fixture tutorFixture(int candidateCount, ScriptedModelInvocationPort adapter) {
    var chains = mock(ModelCandidateChainPort.class);
    var eligibility = mock(CandidateEligibilityService.class);
    var audit = mock(RoutingAuditPort.class);
    var candidates = java.util.stream.IntStream.range(0, candidateCount).mapToObj(index -> {
      String suffix = String.valueOf((char) ('A' + index));
      return new ModelCandidateChainPort.ModelCandidate(index, new ModelDeploymentSummary(UUID.randomUUID(),
          "provider-" + suffix.toLowerCase(java.util.Locale.ROOT), "model-" + suffix, "1", "ENABLED"),
          UUID.randomUUID());
    }).toList();
    when(chains.loadRuntime(ModelFunction.TUTOR)).thenReturn(
        new ModelCandidateChainPort.RuntimeChain(ModelFunction.TUTOR, true, candidates));
    when(eligibility.isEligible(any(ModelCandidateChainPort.ModelCandidate.class))).thenReturn(true);
    var service = ModelInvocationServiceTestFactory.create(mock(FunctionModelConfigRepository.class),
        mock(ModelDeploymentRepository.class), List.of(adapter), GatewayExecutor.disabled(),
        new TutorRoutingDependencies(chains, eligibility,
            new RoutingObservability(audit, new RoutingMetrics(null))));
    return new Fixture(adapter, audit, candidates, service);
  }

  private static ProviderException failure(ProviderFailureCategory category) {
    return new ProviderException("CONTROLLED_FAILURE", "safe", null, ProviderFailure.of(category));
  }

  private record Fixture(ScriptedModelInvocationPort adapter, RoutingAuditPort auditPort,
      List<ModelCandidateChainPort.ModelCandidate> candidates, ModelInvocationService service) {
    private ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult invokeTutor() {
      return service.invokeWithActor(ModelFunction.TUTOR, "system", "question", BDD_TIMEOUT,
          new CallerIdentity("bdd", UUID.randomUUID(), "us4925", null));
    }

    private RoutingAuditEvent audit() {
      var capture = ArgumentCaptor.forClass(RoutingAuditEvent.class);
      verify(auditPort, timeout(1000)).record(capture.capture());
      return capture.getValue();
    }

    private void assertModels(String... expected) {
      assertThat(adapter.invocations()).extracting(ResolvedModelInvocation::modelId)
          .containsExactly(expected);
    }
  }
}
