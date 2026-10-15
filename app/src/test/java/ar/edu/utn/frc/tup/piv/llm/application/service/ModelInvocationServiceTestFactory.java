package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingObservability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorRoutingDependencies;
import java.util.List;
import java.util.Optional;
import org.mockito.Mockito;

/** Creates the complete service with explicit doubles for its infrastructure dependencies. */
public final class ModelInvocationServiceTestFactory {
  private ModelInvocationServiceTestFactory() {}

  public static ModelInvocationService create(
      FunctionModelAssignmentPort configs,
      ModelDeploymentPort deployments,
      List<ModelInvocationPort> adapters,
      GatewayExecutor executor) {
    return new ModelInvocationService(
        configs,
        deployments,
        adapters,
        executor,
        Optional.empty(),
        Optional.empty());
  }

  public static ModelInvocationService create(
      FunctionModelAssignmentPort configs,
      ModelDeploymentPort deployments,
      List<ModelInvocationPort> adapters) {
    return create(configs, deployments, adapters, GatewayExecutor.disabled());
  }

  public static ModelInvocationService create(
      FunctionModelAssignmentPort configs,
      ModelDeploymentPort deployments,
      ModelInvocationPort adapter) {
    return create(configs, deployments, List.of(adapter), GatewayExecutor.disabled());
  }

  public static ModelInvocationService create(
      FunctionModelAssignmentPort configs,
      ModelDeploymentPort deployments,
      ModelInvocationPort adapter,
      GatewayExecutor executor) {
    return create(configs, deployments, List.of(adapter), executor);
  }

  public static ModelInvocationService create(
      FunctionModelAssignmentPort configs,
      ModelDeploymentPort deployments,
      List<ModelInvocationPort> adapters,
      ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy policy,
      ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget budget,
      ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog usage) {
    return create(configs, deployments, adapters, new GatewayExecutor(policy, budget, usage));
  }

  public static ModelInvocationService create(
      FunctionModelAssignmentPort configs,
      ModelDeploymentPort deployments,
      List<ModelInvocationPort> adapters,
      GatewayExecutor executor,
      ModelCandidateChainPort chains,
      CandidateEligibilityService eligibility) {
    return new ModelInvocationService(configs, deployments, adapters, executor,
        Optional.of(new TutorRoutingDependencies(chains, eligibility,
            Mockito.mock(RoutingObservability.class))),
        Optional.empty());
  }

  public static ModelInvocationService create(
      FunctionModelAssignmentPort configs,
      ModelDeploymentPort deployments,
      List<ModelInvocationPort> adapters,
      GatewayExecutor executor,
      TutorRoutingDependencies routing) {
    var completeRouting = new TutorRoutingDependencies(
        java.util.Objects.requireNonNullElseGet(routing.chains(),
            () -> Mockito.mock(ModelCandidateChainPort.class)),
        java.util.Objects.requireNonNullElseGet(routing.eligibility(),
            () -> Mockito.mock(CandidateEligibilityService.class)),
        java.util.Objects.requireNonNullElseGet(routing.observability(),
            () -> Mockito.mock(RoutingObservability.class)));
    return new ModelInvocationService(configs, deployments, adapters, executor, Optional.of(completeRouting),
        Optional.empty());
  }
}
