package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionModelFailureException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class GatewayQuestionModelTest {

  private static final UUID DEPLOYMENT_ID = UUID.randomUUID();
  private static final ModelDeploymentSummary DEPLOYMENT =
      new ModelDeploymentSummary(DEPLOYMENT_ID, "Fake", "fake-gen-v1", "1", "enabled");

  private final List<ResolvedModelInvocation> received = new ArrayList<>();

  private static FunctionModelConfigRepository configs(
      Optional<FunctionModelConfigRepository.Config> config) {
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(ModelFunction.GENERATOR)).thenReturn(config);
    return configs;
  }

  private static ModelDeploymentRepository deployments(Optional<ModelDeploymentSummary> deployment) {
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(any())).thenReturn(deployment);
    return deployments;
  }

  private ModelInvocationPort port(Function<ResolvedModelInvocation, ModelInvocationResult> reply) {
    return new ModelInvocationPort() {
      @Override
      public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
        received.add(invocation);
        return reply.apply(invocation);
      }

      @Override
      public String provider() {
        return "fake";
      }

      @Override
      public String model() {
        return "fake-gen-v1";
      }
    };
  }

  private GatewayQuestionModel model(
      Optional<FunctionModelConfigRepository.Config> config,
      Optional<ModelDeploymentSummary> deployment,
      ModelInvocationPort port) {
    return new GatewayQuestionModel(
        configs(config),
        deployments(deployment),
        port,
        GatewayExecutor.disabled(),
        Duration.ofSeconds(2));
  }

  private static Optional<FunctionModelConfigRepository.Config> enabled() {
    return Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true));
  }

  @Test
  void callsTheAssignedDeploymentThroughTheGatewayWithTheGeneratorFunction() {
    var model =
        model(
            enabled(),
            Optional.of(DEPLOYMENT),
            port(invocation -> new ModelInvocationResult("{}", "fake", "fake-gen-v1", 12, 3)));

    var result = model.ask("sistema", "usuario");

    assertThat(result.text()).isEqualTo("{}");
    assertThat(result.inputTokens()).isEqualTo(12);
    var invocation = received.get(0);
    assertThat(invocation.request().function()).isEqualTo(ModelFunction.GENERATOR);
    assertThat(invocation.request().systemPrompt()).isEqualTo("sistema");
    assertThat(invocation.request().userPrompt()).isEqualTo("usuario");
    assertThat(invocation.request().modelId()).isEqualTo("fake-gen-v1");
    assertThat(invocation.deployment()).isEqualTo(DEPLOYMENT);
  }

  @Test
  void aProviderWithoutTokenCountsStillWorks() {
    var model =
        model(
            enabled(),
            Optional.of(DEPLOYMENT),
            port(invocation -> new ModelInvocationResult("{}", "fake", "fake-gen-v1")));

    assertThat(model.ask("s", "u").text()).isEqualTo("{}");
  }

  @Test
  void aDeploymentWithoutProviderStillRuns() {
    var anonymous = new ModelDeploymentSummary(DEPLOYMENT_ID, null, "m", "1", "enabled");
    var model =
        model(
            enabled(),
            Optional.of(anonymous),
            port(invocation -> new ModelInvocationResult("{}", "fake", "m")));

    assertThat(model.ask("s", "u").text()).isEqualTo("{}");
  }

  @Test
  void anEmptyAnswerIsAnInvalidModelResponse() {
    var model =
        model(
            enabled(),
            Optional.of(DEPLOYMENT),
            port(invocation -> new ModelInvocationResult("  ", "fake", "fake-gen-v1")));

    assertThatThrownBy(() -> model.ask("s", "u")).isInstanceOf(InvalidModelResponseException.class);
  }

  @Test
  void aNullAnswerIsAnInvalidModelResponse() {
    var model =
        model(
            enabled(),
            Optional.of(DEPLOYMENT),
            port(invocation -> new ModelInvocationResult(null, "fake", "fake-gen-v1")));

    assertThatThrownBy(() -> model.ask("s", "u")).isInstanceOf(InvalidModelResponseException.class);
  }

  @Test
  void aFunctionWithoutAssignedModelFails() {
    var model = model(Optional.empty(), Optional.of(DEPLOYMENT), port(invocation -> null));

    assertThatThrownBy(() -> model.ask("s", "u"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("no tiene modelo asignado");
  }

  @Test
  void aDisabledFunctionFails() {
    var disabled = Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, false));
    var model = model(disabled, Optional.of(DEPLOYMENT), port(invocation -> null));

    assertThatThrownBy(() -> model.ask("s", "u"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("deshabilitada");
  }

  @Test
  void aMissingDeploymentFails() {
    var model = model(enabled(), Optional.empty(), port(invocation -> null));

    assertThatThrownBy(() -> model.ask("s", "u"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("ya no existe");
  }

  @Test
  void aProviderFailureIsWrappedByTheGateway() {
    var model =
        model(
            enabled(),
            Optional.of(DEPLOYMENT),
            port(
                invocation -> {
                  throw new IllegalStateException("boom");
                }));

    assertThatThrownBy(() -> model.ask("s", "u"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Fallo al invocar el modelo del generador");
  }

  @Test
  void aProviderFailureAfterTheRetriesIsAQuestionModelFailureWithItsCause() {
    var model =
        model(
            enabled(),
            Optional.of(DEPLOYMENT),
            port(
                invocation -> {
                  throw new IllegalStateException("boom");
                }));

    assertThatThrownBy(() -> model.ask("s", "u"))
        .isInstanceOf(QuestionModelFailureException.class)
        .hasMessage(GatewayQuestionModel.PROVIDER_FAILURE_MESSAGE)
        .hasRootCauseMessage("boom");
  }

  @Test
  void anotherGatewayRejectionKeepsItsOwnTypeAndMessage() {
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any())).thenThrow(new IllegalStateException("presupuesto agotado"));
    var model =
        new GatewayQuestionModel(
            configs(enabled()),
            deployments(Optional.of(DEPLOYMENT)),
            port(invocation -> null),
            executor,
            Duration.ofSeconds(2));

    assertThatThrownBy(() -> model.ask("s", "u"))
        .isExactlyInstanceOf(IllegalStateException.class)
        .hasMessage("presupuesto agotado");
  }

  @Test
  void theDefaultTimeoutIsOneMinute() {
    assertThat(GatewayQuestionModel.DEFAULT_TIMEOUT).isEqualTo(Duration.ofSeconds(60));
  }

  @Test
  void usesTheCourseGeneratorWhenTheScopeCarriesACohort() {
    UUID course = UUID.randomUUID();
    var configs = mock(FunctionModelConfigRepository.class);
    var own = UUID.randomUUID();
    when(configs.find(ModelFunction.GENERATOR, course))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(own, true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(own)).thenReturn(Optional.of(
        new ModelDeploymentSummary(own, "Fake", "fake-course-gen", "1", "enabled")));
    var model = new GatewayQuestionModel(
        configs,
        deployments,
        port(invocation -> new ModelInvocationResult("{}", "fake", "fake-course-gen", 1, 1)),
        GatewayExecutor.disabled(),
        Duration.ofSeconds(2));

    var result = ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope.with(
        new ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution(
            ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain.GENERATOR, course, null),
        () -> model.ask("sistema", "usuario"));

    assertThat(result.text()).isEqualTo("{}");
    assertThat(received.get(0).deployment().id()).isEqualTo(own);
  }

  @Test
  void aDeploymentWithoutAKnownKeyStillCallsWithoutCredential() {
    var deployments = deployments(Optional.of(DEPLOYMENT));
    when(deployments.credentialOf(DEPLOYMENT_ID)).thenReturn(Optional.empty());
    var targets = new ArrayList<GatewayExecutor.Target>();
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any())).thenAnswer(call -> {
      targets.add(call.<GatewayExecutor.Spec<?>>getArgument(0).target());
      throw new IllegalStateException("cortado");
    });
    var model = new GatewayQuestionModel(configs(enabled()), deployments, port(invocation -> null), executor,
        Duration.ofSeconds(2));

    assertThatThrownBy(() -> model.ask("s", "u")).isInstanceOf(IllegalStateException.class);
    assertThat(targets).singleElement().satisfies(target -> {
      assertThat(target.credentialId()).isNull();
      assertThat(target.breakerKey()).isEqualTo("fake");
    });
  }

  @Test
  void theSystemModelCallCarriesTheKeyOfItsDeployment() {
    UUID credential = UUID.randomUUID();
    var deployments = deployments(Optional.of(DEPLOYMENT));
    when(deployments.credentialOf(DEPLOYMENT_ID)).thenReturn(Optional.of(credential));
    var targets = new ArrayList<GatewayExecutor.Target>();
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any())).thenAnswer(call -> {
      targets.add(call.<GatewayExecutor.Spec<?>>getArgument(0).target());
      throw new IllegalStateException("cortado");
    });
    var model = new GatewayQuestionModel(configs(enabled()), deployments, port(invocation -> null), executor,
        Duration.ofSeconds(2));

    assertThatThrownBy(() -> model.ask("s", "u")).isInstanceOf(IllegalStateException.class);
    assertThat(targets).singleElement()
        .extracting(GatewayExecutor.Target::credentialId).isEqualTo(credential);
  }
}
