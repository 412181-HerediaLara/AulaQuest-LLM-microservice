package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingObservability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorRoutingDependencies;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ModelInvocationServiceCoverageTest {

  @Test
  void refusesToInvokeADisabledFunction() {
    var configs = configs(false);
    Adapter adapter = request -> new ModelInvocationResult("ok", "fake", "fake-socratic-v1");
    var service =
        ModelInvocationServiceTestFactory.create(configs, mock(ModelDeploymentRepository.class), adapter);

    assertThatThrownBy(
            () -> service.invoke(ModelFunction.TUTOR, "system", "pregunta", Duration.ofSeconds(1)))
        .isInstanceOf(ModelUnavailableException.class)
        .hasMessageContaining("deshabilitada");
  }

  @Test
  void wrapsAdapterFailuresPreservingTheCause() {
    var service =
        serviceWithAdapter(
            request -> {
              throw new IllegalStateException("boom");
            });

    assertThatThrownBy(
            () -> service.invoke(ModelFunction.TUTOR, "system", "pregunta", Duration.ofSeconds(1)))
        .isInstanceOf(ModelUnavailableException.class)
        .hasMessageContaining("Fallo al invocar el modelo de tutor");
  }

  @Test
  void interruptionIsReAssertedAndWrapped() {
    // CompletableFuture.get(timeout, unit) no relanza la interrupción si la
    // tarea ya terminó (short-circuitea antes de chequearla): el adaptador
    // debe bloquear de verdad para no perder la carrera contra un hilo
    // virtual que complete demasiado rápido (era flaky en CI).
    var neverCompletes = new java.util.concurrent.CountDownLatch(1);
    var service =
        serviceWithAdapter(
            request -> {
              try {
                neverCompletes.await();
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              return new ModelInvocationResult("ok", "fake", "fake-socratic-v1");
            });
    Thread.currentThread().interrupt();
    try {
      assertThatThrownBy(
              () ->
                  service.invoke(ModelFunction.TUTOR, "system", "pregunta", Duration.ofSeconds(5)))
          .isInstanceOf(ModelUnavailableException.class)
          .hasMessageContaining("interrumpida");
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  void usesTheSingleRuntimePortWithTheResolvedDeployment() {
    ModelInvocationPort generic =
        port(
            invocation ->
                new ModelInvocationResult(
                    invocation.modelId(), invocation.providerKey(), invocation.modelId()));
    var service =
        ModelInvocationServiceTestFactory.create(configs(true), fakeDeployment(), List.of(generic));

    var result =
        service.invoke(ModelFunction.TUTOR, "system", "pregunta", Duration.ofSeconds(1));

    assertThat(result.text()).isEqualTo("fake-socratic-v1");
    assertThat(result.provider()).isEqualTo("fake");
  }

  @Test
  void failsWhenMoreThanOneRuntimePortIsRegistered() {
    assertThatThrownBy(
            () ->
                ModelInvocationServiceTestFactory.create(
                    configs(true),
                    fakeDeployment(),
                    List.of(
                        port(invocation -> new ModelInvocationResult("a", "fake", "m")),
                        port(invocation -> new ModelInvocationResult("b", "fake", "m")))))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("único ModelInvocationPort runtime");
  }

  @Test
  void rejectsIncompleteRoutingWiringAtConstructionTime() {
    assertThatThrownBy(() -> new ModelInvocationService(
        configs(true),
        fakeDeployment(),
        List.of(port(request -> new ModelInvocationResult("ok", "fake", "m"))),
        GatewayExecutor.disabled(),
        Optional.of(new TutorRoutingDependencies(null, null, mock(RoutingObservability.class))),
        Optional.empty()))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("routing.chains");
  }

  private static ModelInvocationPort port(Adapter invocation) {
    return new ModelInvocationPort() {
      @Override
      public String provider() {
        return "deployment-selected";
      }

      @Override
      public String model() {
        return "deployment-selected";
      }

      @Override
      public ModelInvocationResult invoke(ResolvedModelInvocation request) {
        return invocation.invoke(request);
      }
    };
  }

  private FunctionModelConfigRepository configs(boolean enabled) {
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.findConfiguration(ModelFunction.TUTOR))
        .thenReturn(
            Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), enabled)));
    return configs;
  }

  private ModelInvocationService serviceWithAdapter(Adapter adapter) {
    return ModelInvocationServiceTestFactory.create(configs(true), fakeDeployment(), adapter);
  }

  private ModelDeploymentRepository fakeDeployment() {
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(any()))
        .thenReturn(
            Optional.of(
                new ModelDeploymentSummary(
                    UUID.randomUUID(), "fake", "fake-socratic-v1", "1.0", "ENABLED")));
    return deployments;
  }

  @FunctionalInterface
  private interface Adapter extends ModelInvocationPort {
    @Override
    default String provider() {
      return "fake";
    }

    @Override
    default String model() {
      return "fake-socratic-v1";
    }
  }
}
