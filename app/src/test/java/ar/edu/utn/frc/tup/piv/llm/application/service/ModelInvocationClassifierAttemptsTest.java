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
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** El clasificador del tutor (MODERATOR) tiene un solo intento y sus respaldos comparten su
 * tope, también por el camino de respaldos globales. Las demás funciones siguen reintentando. */
class ModelInvocationClassifierAttemptsTest {
  /** Tres intentos y sin pausa, como la política del servidor pero rápida. */
  private static final GatewayPolicy RETRYING =
      new GatewayPolicy(3, Duration.ZERO, Integer.MAX_VALUE, 100f, Duration.ofSeconds(1));
  private static final ModelDeploymentSummary PRIMARY =
      new ModelDeploymentSummary(UUID.randomUUID(), "fake", "primary", "1", "ENABLED");
  private static final ModelDeploymentSummary BACKUP =
      new ModelDeploymentSummary(UUID.randomUUID(), "fake", "backup", "1", "ENABLED");

  private final FunctionModelAssignmentPort configs = mock(FunctionModelAssignmentPort.class);
  private final ModelDeploymentPort deployments = mock(ModelDeploymentPort.class);
  private final FunctionFallbackPort fallbacks = mock(FunctionFallbackPort.class);
  private final List<ResolvedModelInvocation> calls = new ArrayList<>();

  private ModelInvocationService service(
      ModelFunction function, List<UUID> backups,
      Function<ResolvedModelInvocation, ModelInvocationResult> answer) {
    when(configs.findConfiguration(function))
        .thenReturn(Optional.of(new FunctionModelConfiguration(PRIMARY.id(), true)));
    when(deployments.byId(PRIMARY.id())).thenReturn(Optional.of(PRIMARY));
    when(deployments.byId(BACKUP.id())).thenReturn(Optional.of(BACKUP));
    when(fallbacks.findFallbackDeployments(function)).thenReturn(backups);
    ModelInvocationPort adapter = new ModelInvocationPort() {
      @Override
      public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
        calls.add(invocation);
        return answer.apply(invocation);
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
    return new ModelInvocationService(configs, deployments, List.of(adapter),
        new GatewayExecutor(RETRYING, new GatewayBudget(), new GatewayUsageLog()),
        Optional.empty(), Optional.of(fallbacks));
  }

  private static ModelInvocationResult failing(ResolvedModelInvocation invocation) {
    throw new IllegalStateException("el proveedor no responde");
  }

  @Test
  void theClassifierTriesOnceEvenThroughTheGlobalFallbackPath() {
    var service = service(ModelFunction.MODERATOR, List.of(), ModelInvocationClassifierAttemptsTest::failing);

    assertThatThrownBy(() -> service.invoke(
        ModelFunction.MODERATOR, "system", "mensaje", Duration.ofSeconds(1)))
        .isInstanceOf(IllegalStateException.class);

    assertThat(calls).hasSize(1);
  }

  @Test
  void otherFunctionsKeepRetrying() {
    var service = service(ModelFunction.GENERATOR, List.of(), ModelInvocationClassifierAttemptsTest::failing);

    assertThatThrownBy(() -> service.invoke(
        ModelFunction.GENERATOR, "system", "mensaje", Duration.ofSeconds(1)))
        .isInstanceOf(IllegalStateException.class);

    assertThat(calls).hasSize(3);
  }

  @Test
  void theClassifierBackupGetsOnlyWhatIsLeftOfItsLimit() {
    var service = service(ModelFunction.MODERATOR, List.of(BACKUP.id()), invocation ->
        invocation.deployment().id().equals(BACKUP.id())
            ? new ModelInvocationResult("{\"intent\":\"legitimate\"}", "fake", BACKUP.modelId())
            : failing(invocation));

    var result = service.invoke(ModelFunction.MODERATOR, "system", "mensaje", Duration.ofSeconds(1));

    assertThat(result.text()).contains("legitimate");
    assertThat(calls).hasSize(2);
    Duration backupTimeout = calls.get(1).request().timeout();
    assertThat(backupTimeout).isPositive().isLessThan(Duration.ofSeconds(1));
  }

  @Test
  void aClassifierThatUsedItsWholeLimitDoesNotTryTheBackup() {
    var service = service(ModelFunction.MODERATOR, List.of(BACKUP.id()), invocation -> {
      if (invocation.deployment().id().equals(BACKUP.id())) {
        return new ModelInvocationResult("{\"intent\":\"legitimate\"}", "fake", BACKUP.modelId());
      }
      try {
        Thread.sleep(300);
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
      }
      return failing(invocation);
    });

    assertThatThrownBy(() -> service.invoke(
        ModelFunction.MODERATOR, "system", "mensaje", Duration.ofMillis(100)))
        .isInstanceOf(RuntimeException.class);

    assertThat(calls).extracting(call -> call.deployment().id()).containsExactly(PRIMARY.id());
  }

  @Test
  void otherFunctionBackupsKeepTheFullLimit() {
    var service = service(ModelFunction.GENERATOR, List.of(BACKUP.id()),
        ModelInvocationClassifierAttemptsTest::failing);

    assertThatThrownBy(() -> service.invoke(
        ModelFunction.GENERATOR, "system", "mensaje", Duration.ofSeconds(1)))
        .isInstanceOf(IllegalStateException.class);

    var backupCalls = calls.stream()
        .filter(call -> call.deployment().id().equals(BACKUP.id())).toList();
    assertThat(backupCalls).isNotEmpty()
        .allSatisfy(call -> assertThat(call.request().timeout()).isEqualTo(Duration.ofSeconds(1)));
  }
}
