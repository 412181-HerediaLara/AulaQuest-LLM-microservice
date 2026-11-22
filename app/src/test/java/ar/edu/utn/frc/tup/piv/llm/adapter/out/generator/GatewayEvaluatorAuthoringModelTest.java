package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AuthoringModelScope;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Asistente del evaluador por el AI Gateway: la llamada lleva la key del modelo asignado. */
class GatewayEvaluatorAuthoringModelTest {

  private static final UUID DEPLOYMENT_ID = UUID.randomUUID();
  private static final ModelDeploymentSummary DEPLOYMENT =
      new ModelDeploymentSummary(DEPLOYMENT_ID, "OpenRouter", "openai/gpt-oss-120b", "1", "enabled");

  @Test
  void theCallCarriesTheKeyOfItsDeployment() {
    UUID credential = UUID.randomUUID();
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(eq(ModelFunction.GENERATOR), any()))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(DEPLOYMENT_ID)).thenReturn(Optional.of(DEPLOYMENT));
    when(deployments.credentialOf(DEPLOYMENT_ID)).thenReturn(Optional.of(credential));
    var targets = new ArrayList<GatewayExecutor.Target>();
    var reply = new ModelInvocationResult("ok", "openrouter", "openai/gpt-oss-120b", 10, 5);
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any())).thenAnswer(call -> {
      targets.add(call.<GatewayExecutor.Spec<?>>getArgument(0).target());
      return reply;
    });
    var model = new GatewayEvaluatorAuthoringModel(configs, deployments, mock(ModelInvocationPort.class), executor);

    assertThat(model.ask("s", "u")).isSameAs(reply);
    assertThat(targets).singleElement()
        .extracting(GatewayExecutor.Target::credentialId).isEqualTo(credential);
  }

  @Test
  void theConfiguredTimeoutReachesTheGatewayAndTheProvider() {
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(eq(ModelFunction.GENERATOR), any()))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(DEPLOYMENT_ID)).thenReturn(Optional.of(DEPLOYMENT));
    var port = mock(ModelInvocationPort.class);
    var reply = new ModelInvocationResult("{}", "openrouter", "openai/gpt-oss-120b", 10, 5);
    when(port.invoke(any(ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation.class)))
        .thenReturn(reply);
    var timeouts = new ArrayList<Duration>();
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any())).thenAnswer(call -> {
      var spec = call.<GatewayExecutor.Spec<?>>getArgument(0);
      timeouts.add(spec.timeout());
      return spec.execution().callbacks().call().get();
    });
    var model = new GatewayEvaluatorAuthoringModel(configs, deployments, port, executor,
        new ar.edu.utn.frc.tup.piv.llm.application.parameter.GeneratorCallProperties(Duration.ofMinutes(4)));

    model.ask("s", "u");

    var invocation = org.mockito.ArgumentCaptor.forClass(
        ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation.class);
    org.mockito.Mockito.verify(port).invoke(invocation.capture());
    assertThat(timeouts).containsExactly(Duration.ofMinutes(4));
    assertThat(invocation.getValue().request().timeout()).isEqualTo(Duration.ofMinutes(4));
  }

  @Test
  void withoutConfigurationTheCallWaitsTwoMinutes() {
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(eq(ModelFunction.GENERATOR), any()))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(DEPLOYMENT_ID)).thenReturn(Optional.of(DEPLOYMENT));
    var timeouts = new ArrayList<Duration>();
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any())).thenAnswer(call -> {
      timeouts.add(call.<GatewayExecutor.Spec<?>>getArgument(0).timeout());
      return new ModelInvocationResult("ok", "openrouter", "openai/gpt-oss-120b", 10, 5);
    });

    new GatewayEvaluatorAuthoringModel(configs, deployments, mock(ModelInvocationPort.class), executor).ask("s", "u");

    assertThat(timeouts).containsExactly(Duration.ofMinutes(2));
  }

  @Test
  void aShortCallCarriesItsOwnOutputCap() {
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(eq(ModelFunction.GENERATOR), any()))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(DEPLOYMENT_ID)).thenReturn(Optional.of(DEPLOYMENT));
    var port = mock(ModelInvocationPort.class);
    var reply = new ModelInvocationResult("{}", "openrouter", "openai/gpt-oss-120b", 10, 5);
    when(port.invoke(any(ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation.class)))
        .thenReturn(reply);
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any())).thenAnswer(call -> call.<GatewayExecutor.Spec<?>>getArgument(0)
        .execution().callbacks().call().get());
    var model = new GatewayEvaluatorAuthoringModel(configs, deployments, port, executor);

    assertThat(model.ask("s", "u", 300)).isSameAs(reply);
    var invocation = org.mockito.ArgumentCaptor.forClass(
        ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation.class);
    org.mockito.Mockito.verify(port).invoke(invocation.capture());
    assertThat(invocation.getValue().maxOutputTokens()).isEqualTo(300);
  }

  @Test
  void aRateLimitWaitsAndRepeatsTheSameCall() {
    var reply = new ModelInvocationResult("ok", "groq", "openai/gpt-oss-120b", 10, 5);
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any())).thenThrow(unavailable(ProviderFailure.http(429))).thenReturn(reply);
    var pauses = new ArrayList<Long>();

    assertThat(model(executor, pauses::add).ask("s", "u")).isSameAs(reply);
    assertThat(pauses).containsExactly(15_000L);
  }

  @Test
  void aCapacityLimitWithoutStatusAlsoWaits() {
    var reply = new ModelInvocationResult("ok", "groq", "openai/gpt-oss-120b", 10, 5);
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any()))
        .thenThrow(unavailable(ProviderFailure.of(ProviderFailureCategory.CAPACITY_LIMITED)))
        .thenReturn(reply);
    var pauses = new ArrayList<Long>();

    assertThat(model(executor, pauses::add).ask("s", "u", 300)).isSameAs(reply);
    assertThat(pauses).containsExactly(15_000L);
  }

  @Test
  void aPersistentRateLimitGivesUpAfterThreeWaits() {
    var executor = mock(GatewayExecutor.class);
    var failure = unavailable(ProviderFailure.http(429));
    when(executor.run(any())).thenThrow(failure);
    var pauses = new ArrayList<Long>();

    assertThatThrownBy(() -> model(executor, pauses::add).ask("s", "u")).isSameAs(failure);
    assertThat(pauses).containsExactly(15_000L, 30_000L, 60_000L);
  }

  @Test
  void anotherProviderFailureGoesUpWithoutWaiting() {
    var executor = mock(GatewayExecutor.class);
    var failure = unavailable(ProviderFailure.http(500));
    when(executor.run(any())).thenThrow(failure);
    var pauses = new ArrayList<Long>();

    assertThatThrownBy(() -> model(executor, pauses::add).ask("s", "u")).isSameAs(failure);
    assertThat(pauses).isEmpty();
  }

  @Test
  void aFailureWithoutProviderCauseGoesUpWithoutWaiting() {
    var executor = mock(GatewayExecutor.class);
    var failure = new ModelUnavailableException("Fallo", new IllegalStateException("breaker abierto"));
    when(executor.run(any())).thenThrow(failure);
    var pauses = new ArrayList<Long>();

    assertThatThrownBy(() -> model(executor, pauses::add).ask("s", "u")).isSameAs(failure);
    assertThat(pauses).isEmpty();
  }

  @Test
  void aStoppedWaitGivesUpWithTheRateLimit() {
    var executor = mock(GatewayExecutor.class);
    var failure = unavailable(ProviderFailure.http(429));
    when(executor.run(any())).thenThrow(failure);

    try {
      assertThatThrownBy(() -> model(executor, millis -> {
        throw new InterruptedException();
      }).ask("s", "u")).isSameAs(failure);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  void theWaitDoublesUpToOneMinute() {
    assertThat(List.of(0, 1, 2, 3, 10).stream().map(GatewayEvaluatorAuthoringModel::waitFor))
        .containsExactly(Duration.ofSeconds(15), Duration.ofSeconds(30), Duration.ofSeconds(60),
            Duration.ofSeconds(60), Duration.ofSeconds(60));
  }

  private static GatewayEvaluatorAuthoringModel model(GatewayExecutor executor,
      GatewayEvaluatorAuthoringModel.Pause pause) {
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(eq(ModelFunction.GENERATOR), any()))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(DEPLOYMENT_ID)).thenReturn(Optional.of(DEPLOYMENT));
    return new GatewayEvaluatorAuthoringModel(configs, deployments, mock(ModelInvocationPort.class), executor, pause);
  }

  // Como la arma el gateway: la falla del proveedor queda envuelta como causa.
  private static ModelUnavailableException unavailable(ProviderFailure metadata) {
    var provider = new ProviderException("PROVIDER_HTTP_" + metadata.httpStatus(), "Proveedor", null, metadata);
    return new ModelUnavailableException("Fallo al invocar el modelo del asistente del evaluador",
        new RuntimeException("Proveedor", provider));
  }

  @Test
  void aChosenModelIsUsedThroughTheGatewayWhenGeneratorIsEnabled() {
    UUID chosenId = UUID.randomUUID();
    UUID credential = UUID.randomUUID();
    var chosen = new ModelDeploymentSummary(chosenId, "Groq", "llama-3.3-70b", "1", "enabled");
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(eq(ModelFunction.GENERATOR), any()))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(chosenId)).thenReturn(Optional.of(chosen));
    when(deployments.credentialOf(chosenId)).thenReturn(Optional.of(credential));
    var targets = new ArrayList<GatewayExecutor.Target>();
    var reply = new ModelInvocationResult("ok", "groq", "llama-3.3-70b", 10, 5);
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any())).thenAnswer(call -> {
      targets.add(call.<GatewayExecutor.Spec<?>>getArgument(0).target());
      return reply;
    });
    var model = new GatewayEvaluatorAuthoringModel(configs, deployments, mock(ModelInvocationPort.class), executor);

    var answer = AuthoringModelScope.with(chosenId, () -> model.ask("s", "u"));

    assertThat(answer).isSameAs(reply);
    assertThat(targets).singleElement().satisfies(target -> {
      assertThat(target.credentialId()).isEqualTo(credential);
      assertThat(target.model()).isEqualTo("llama-3.3-70b");
      assertThat(target.function()).isEqualTo(ModelFunction.GENERATOR);
    });
    org.mockito.Mockito.verify(deployments).byId(chosenId);
    org.mockito.Mockito.verify(deployments, org.mockito.Mockito.never()).byId(DEPLOYMENT_ID);
  }

  @Test
  void aChosenModelThatNoLongerExistsFailsTheCallWithoutFallingBackToAnotherModel() {
    UUID gone = UUID.randomUUID();
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(eq(ModelFunction.GENERATOR), any()))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(gone)).thenReturn(Optional.empty());
    var executor = mock(GatewayExecutor.class);
    var model = new GatewayEvaluatorAuthoringModel(configs, deployments, mock(ModelInvocationPort.class), executor);

    assertThatThrownBy(() -> AuthoringModelScope.with(gone, () -> model.ask("s", "u")))
        .isInstanceOf(IllegalStateException.class).hasMessageContaining("elegido");
    org.mockito.Mockito.verifyNoInteractions(executor);
  }

  @Test
  void aChosenModelCannotBypassDisabledGenerator() {
    assertChosenModelRequiresEnabledGenerator(
        Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, false)));
  }

  @Test
  void aChosenModelCannotBypassMissingGeneratorConfig() {
    assertChosenModelRequiresEnabledGenerator(Optional.empty());
  }

  private void assertChosenModelRequiresEnabledGenerator(Optional<FunctionModelConfigRepository.Config> config) {
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(eq(ModelFunction.GENERATOR), any())).thenReturn(config);
    var deployments = mock(ModelDeploymentRepository.class);
    var port = mock(ModelInvocationPort.class);
    var executor = mock(GatewayExecutor.class);
    var model = new GatewayEvaluatorAuthoringModel(configs, deployments, port, executor);

    assertThatThrownBy(() -> AuthoringModelScope.with(UUID.randomUUID(), () -> model.ask("s", "u")))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("La función generator no tiene modelo habilitado");
    org.mockito.Mockito.verifyNoInteractions(deployments, port, executor);
  }

  @Test
  void theScopeIsRestoredSoALaterCallUsesTheGeneratorAgain() {
    UUID chosenId = UUID.randomUUID();
    AuthoringModelScope.with(chosenId, () -> AuthoringModelScope.with(null, () -> {
      assertThat(AuthoringModelScope.current()).isEmpty();
      return null;
    }));
    assertThat(AuthoringModelScope.current()).isEmpty();
    AuthoringModelScope.with(chosenId, () -> {
      assertThat(AuthoringModelScope.current()).contains(chosenId);
      return null;
    });
  }

  @Test
  void withoutAFunctionTheModelStillCallsGenerator() {
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(eq(ModelFunction.GENERATOR), any()))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(DEPLOYMENT_ID)).thenReturn(Optional.of(DEPLOYMENT));
    var targets = new ArrayList<GatewayExecutor.Target>();
    var reply = new ModelInvocationResult("ok", "openrouter", "openai/gpt-oss-120b", 10, 5);
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any())).thenAnswer(call -> {
      targets.add(call.<GatewayExecutor.Spec<?>>getArgument(0).target());
      return reply;
    });
    var model = new GatewayEvaluatorAuthoringModel(configs, deployments, mock(ModelInvocationPort.class), executor);

    assertThat(model.ask("s", "u")).isSameAs(reply);
    assertThat(targets).singleElement().extracting(GatewayExecutor.Target::function)
        .isEqualTo(ModelFunction.GENERATOR);
  }

  @Test
  void forCalibrationCopilotTheCallUsesItsOwnAssignmentAndFunction() {
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(eq(ModelFunction.CALIBRATION_COPILOT), any()))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(DEPLOYMENT_ID)).thenReturn(Optional.of(DEPLOYMENT));
    var targets = new ArrayList<GatewayExecutor.Target>();
    var reply = new ModelInvocationResult("ok", "openrouter", "openai/gpt-oss-120b", 10, 5);
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any())).thenAnswer(call -> {
      targets.add(call.<GatewayExecutor.Spec<?>>getArgument(0).target());
      return reply;
    });
    var base = new GatewayEvaluatorAuthoringModel(configs, deployments, mock(ModelInvocationPort.class), executor);

    assertThat(base.forFunction(ModelFunction.GENERATOR)).isSameAs(base);
    assertThat(base.forFunction(ModelFunction.CALIBRATION_COPILOT).ask("s", "u")).isSameAs(reply);
    assertThat(targets).singleElement().extracting(GatewayExecutor.Target::function)
        .isEqualTo(ModelFunction.CALIBRATION_COPILOT);
    org.mockito.Mockito.verify(configs, org.mockito.Mockito.never())
        .find(eq(ModelFunction.GENERATOR), any());
  }
}
