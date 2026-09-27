package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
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
        new ModelInvocationService(configs, mock(ModelDeploymentRepository.class), adapter);

    assertThatThrownBy(
            () -> service.invoke(ModelFunction.TUTOR, "system", "pregunta", Duration.ofSeconds(1)))
        .isInstanceOf(IllegalStateException.class)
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
        .isInstanceOf(IllegalStateException.class)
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
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("interrumpida");
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  void providerWithoutDedicatedPortFallsBackToTheDeploymentSelectedPort() {
    // Desde la V26 el fake vive en ProviderRegistry y no tiene port propio:
    // tiene que atenderlo el port genérico "deployment-selected".
    ModelInvocationPort generic =
        port(
            "deployment-selected",
            request -> new ModelInvocationResult("¿Qué probaste?", "fake", "fake-socratic-v1"));
    var service =
        new ModelInvocationService(configs(true), fakeDeployment(), List.of(generic));

    var result =
        service.invoke(ModelFunction.TUTOR, "system", "pregunta", Duration.ofSeconds(1));

    assertThat(result.text()).isEqualTo("¿Qué probaste?");
  }

  @Test
  void failsWhenNeitherTheProviderPortNorTheGenericPortExist() {
    ModelInvocationPort other =
        port("groq", request -> new ModelInvocationResult("ok", "groq", "gpt-oss-20b"));
    var service = new ModelInvocationService(configs(true), fakeDeployment(), List.of(other));

    assertThatThrownBy(
            () -> service.invoke(ModelFunction.TUTOR, "system", "pregunta", Duration.ofSeconds(1)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("No hay adaptador registrado para el proveedor 'fake'");
  }

  private static ModelInvocationPort port(String provider, Adapter invocation) {
    return new ModelInvocationPort() {
      @Override
      public String provider() {
        return provider;
      }

      @Override
      public String model() {
        return provider;
      }

      @Override
      public ModelInvocationResult invoke(ModelInvocationRequest request) {
        return invocation.invoke(request);
      }
    };
  }

  private FunctionModelConfigRepository configs(boolean enabled) {
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(ModelFunction.TUTOR))
        .thenReturn(
            Optional.of(new FunctionModelConfigRepository.Config(UUID.randomUUID(), enabled)));
    return configs;
  }

  private ModelInvocationService serviceWithAdapter(Adapter adapter) {
    return new ModelInvocationService(configs(true), fakeDeployment(), adapter);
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
