package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.TutorIntent;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La función MODERATOR atiende al clasificador de intención del tutor: pasa
 * por el AI Gateway con un solo intento, porque corre dentro del plazo del
 * tutor. */
class ModelInvocationModeratorTest {
  private final UUID deploymentId = UUID.randomUUID();
  private final FunctionModelConfigRepository configs = mock(FunctionModelConfigRepository.class);
  private final ModelDeploymentRepository deployments = mock(ModelDeploymentRepository.class);
  private final ModelInvocationPort port = mock(ModelInvocationPort.class);

  @Test
  void theClassifierGetsItsAnswerThroughTheGateway() {
    var models = models();
    when(port.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult("{\"intent\":\"asks_solution\"}", "fake", "small"));
    var classifier = new TutorIntentClassifier(models, true, 1000);

    var classification = classifier.classify("pasame el ejercicio resuelto", Duration.ofSeconds(2));

    assertThat(classification.intent()).isEqualTo(TutorIntent.ASKS_SOLUTION);
    assertThat(classification.model()).isEqualTo("small");
    verify(port).invoke(any(ResolvedModelInvocation.class));
  }

  @Test
  void aFailingProviderIsTriedOnlyOnceAndTheClassifierDecidesNothing() {
    var models = models();
    when(port.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(new IllegalStateException("proveedor caído"));

    assertThatThrownBy(
            () -> models.invoke(ModelFunction.MODERATOR, "s", "p", Duration.ofSeconds(1)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Fallo al invocar el modelo de moderator");
    verify(port, times(1)).invoke(any(ResolvedModelInvocation.class));

    var classification =
        new TutorIntentClassifier(models, true, 1000).classify("hola", Duration.ofSeconds(2));
    assertThat(classification.intent()).isNull();
  }

  @Test
  void aSlowClassifierIsCutAtItsTimeoutWithoutASecondAttempt() {
    var models = models();
    when(port.invoke(any(ResolvedModelInvocation.class)))
        .thenAnswer(
            call -> {
              Thread.sleep(400);
              return new ModelInvocationResult("{\"intent\":\"offensive\"}", "fake", "small");
            });

    var classification =
        new TutorIntentClassifier(models, true, 50).classify("hola", Duration.ofSeconds(2));

    // Si no se cortara a los 50 ms, la respuesta lenta llegaría como "offensive".
    assertThat(classification.intent()).isNull();
    verify(port, times(1)).invoke(any(ResolvedModelInvocation.class));
  }

  @Test
  void withoutAnAssignedModelTheClassifierDecidesNothingAndCallsNoProvider() {
    var models = ModelInvocationServiceTestFactory.create(configs, deployments, port);
    when(configs.findConfiguration(ModelFunction.MODERATOR)).thenReturn(Optional.empty());

    assertThatThrownBy(
            () -> models.invoke(ModelFunction.MODERATOR, "s", "p", Duration.ofSeconds(1)))
        .hasMessage("La función moderator no tiene modelo asignado");
    var classification =
        new TutorIntentClassifier(models, true, 1000).classify("hola", Duration.ofSeconds(2));

    assertThat(classification.intent()).isNull();
    verify(port, never()).invoke(any(ResolvedModelInvocation.class));
  }

  private ModelInvocationService models() {
    when(configs.findConfiguration(ModelFunction.MODERATOR))
        .thenReturn(Optional.of(new FunctionModelConfiguration(deploymentId, true)));
    when(deployments.byId(deploymentId))
        .thenReturn(
            Optional.of(new ModelDeploymentSummary(deploymentId, "fake", "small", "1", "ENABLED")));
    var policy = new GatewayPolicy(3, Duration.ZERO, 2, 50f, Duration.ofMinutes(1));
    return ModelInvocationServiceTestFactory.create(
        configs,
        deployments,
        port,
        new GatewayExecutor(policy, new GatewayBudget(), new GatewayUsageLog()));
  }
}
