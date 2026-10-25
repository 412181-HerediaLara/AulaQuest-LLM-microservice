package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionFallbackPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** AUTHORING must not multiply provider calls through runtime fallbacks. */
class AuthoringFallbackTest {
  private static final ModelDeploymentSummary PRIMARY =
      new ModelDeploymentSummary(UUID.randomUUID(), "fake", "authoring-primary", "1", "ENABLED");
  private static final ModelDeploymentSummary BACKUP =
      new ModelDeploymentSummary(UUID.randomUUID(), "fake", "authoring-backup", "1", "ENABLED");

  private final FunctionModelAssignmentPort configs = mock(FunctionModelAssignmentPort.class);
  private final ModelDeploymentPort deployments = mock(ModelDeploymentPort.class);
  private final FunctionFallbackPort fallbacks = mock(FunctionFallbackPort.class);

  private ModelInvocationService service(ModelInvocationPort adapter) {
    when(configs.findConfiguration(ModelFunction.AUTHORING))
        .thenReturn(Optional.of(new FunctionModelConfiguration(PRIMARY.id(), true)));
    when(deployments.byId(PRIMARY.id())).thenReturn(Optional.of(PRIMARY));
    when(deployments.byId(BACKUP.id())).thenReturn(Optional.of(BACKUP));
    when(fallbacks.findFallbackDeployments(ModelFunction.AUTHORING)).thenReturn(List.of(BACKUP.id()));
    return new ModelInvocationService(
        configs, deployments, List.of(adapter), GatewayExecutor.disabled(), Optional.empty(),
        Optional.of(fallbacks));
  }

  private static ModelInvocationPort failingOnce(AtomicInteger calls, RuntimeException failure) {
    return new ModelInvocationPort() {
      @Override
      public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
        calls.incrementAndGet();
        throw failure;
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

  @Test
  void permanentProviderRejectionDoesNotUseTheFallbackChain() {
    AtomicInteger calls = new AtomicInteger();
    var service = service(failingOnce(calls,
        new ProviderException("PROVIDER_HTTP_400", "rejected")));

    assertThatThrownBy(() -> service.invoke(
        ModelFunction.AUTHORING, "system", "user", Duration.ofSeconds(1)))
        .isInstanceOf(RuntimeException.class);
    org.assertj.core.api.Assertions.assertThat(calls).hasValue(1);
    verify(fallbacks, never()).findFallbackDeployments(any());
  }

  @Test
  void retryableProviderFailureDoesNotUseTheFallbackChainOrNestedRetries() {
    AtomicInteger calls = new AtomicInteger();
    var service = service(failingOnce(calls,
        new ProviderException("PROVIDER_HTTP_500", "unavailable")));

    assertThatThrownBy(() -> service.invoke(
        ModelFunction.AUTHORING, "system", "user", Duration.ofSeconds(1)))
        .isInstanceOf(RuntimeException.class);
    org.assertj.core.api.Assertions.assertThat(calls).hasValue(1);
    verify(fallbacks, never()).findFallbackDeployments(any());
  }
}
