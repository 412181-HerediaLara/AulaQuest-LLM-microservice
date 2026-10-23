package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionFallbackPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Real AUTHORING resolution through the configured ModelInvocationService/Gateway. */
class AuthoringRoutingAndBudgetTest {
  private static final UUID COHORT = UUID.randomUUID();
  private static final ModelDeploymentSummary GLOBAL =
      new ModelDeploymentSummary(UUID.randomUUID(), "fake", "authoring-global", "1", "ENABLED");
  private static final ModelDeploymentSummary COURSE =
      new ModelDeploymentSummary(UUID.randomUUID(), "fake", "authoring-course", "1", "ENABLED");

  private final FunctionModelAssignmentPort configs = mock(FunctionModelAssignmentPort.class);
  private final ModelDeploymentPort deployments = mock(ModelDeploymentPort.class);
  private final FunctionFallbackPort fallbacks = mock(FunctionFallbackPort.class);

  private ModelInvocationService service(ModelInvocationPort adapter, GatewayExecutor executor) {
    when(configs.findConfiguration(ModelFunction.AUTHORING))
        .thenReturn(Optional.of(new FunctionModelConfiguration(GLOBAL.id(), true)));
    when(configs.findConfiguration(ModelFunction.AUTHORING, COHORT))
        .thenReturn(Optional.of(new FunctionModelConfiguration(COURSE.id(), true)));
    when(deployments.byId(GLOBAL.id())).thenReturn(Optional.of(GLOBAL));
    when(deployments.byId(COURSE.id())).thenReturn(Optional.of(COURSE));
    return new ModelInvocationService(
        configs, deployments, List.of(adapter), executor, Optional.empty(), Optional.empty());
  }

  @Test
  void theCohortOverrideWinsAndKeepsAuthoringAttribution() {
    AtomicReference<AiCallDomain> domain = new AtomicReference<>();
    ModelInvocationPort adapter = new ModelInvocationPort() {
      @Override
      public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
        domain.set(AiCallScope.current().domain());
        return new ModelInvocationResult("ok", "fake", invocation.deployment().modelId());
      }

      @Override
      public String provider() {
        return "fake";
      }

      @Override
      public String model() {
        return "fake";
      }
    };
    var service = service(adapter, GatewayExecutor.disabled());

    var result = AiCallScope.with(
        new AiCallAttribution(AiCallDomain.AUTHORING, COHORT, UUID.randomUUID()),
        () -> service.invoke(ModelFunction.AUTHORING, "system", "user", Duration.ofSeconds(1)));

    assertThat(result.model()).isEqualTo(COURSE.modelId());
    assertThat(domain.get()).isEqualTo(AiCallDomain.AUTHORING);
  }

  @Test
  void withoutACohortOverrideTheGlobalDeploymentIsUsed() {
    AtomicInteger calls = new AtomicInteger();
    ModelInvocationPort adapter = countingSuccess(calls);
    var service = service(adapter, GatewayExecutor.disabled());

    var result = service.invoke(ModelFunction.AUTHORING, "system", "user", Duration.ofSeconds(1));

    assertThat(result.model()).isEqualTo(GLOBAL.modelId());
    assertThat(calls).hasValue(1);
  }

  @Test
  void anExhaustedAuthoringBudgetBlocksBeforeTheProvider() {
    AtomicInteger calls = new AtomicInteger();
    GatewayBudget budget = new GatewayBudget();
    budget.setLimit(ModelFunction.AUTHORING, new GatewayBudget.Limit(1, BigDecimal.TEN));
    budget.record(ModelFunction.AUTHORING, BigDecimal.ONE);
    var executor =
        new GatewayExecutor(GatewayPolicy.disabled(), budget, new GatewayUsageLog());
    var service = service(countingSuccess(calls), executor);

    assertThatThrownBy(() -> service.invoke(
        ModelFunction.AUTHORING, "system", "user", Duration.ofSeconds(1)))
        .isInstanceOf(BudgetExceededException.class);
    assertThat(calls).hasValue(0);
  }

  private static ModelInvocationPort countingSuccess(AtomicInteger calls) {
    return new ModelInvocationPort() {
      @Override
      public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
        calls.incrementAndGet();
        return new ModelInvocationResult("ok", "fake", invocation.deployment().modelId());
      }

      @Override
      public String provider() {
        return "fake";
      }

      @Override
      public String model() {
        return "fake";
      }
    };
  }
}
