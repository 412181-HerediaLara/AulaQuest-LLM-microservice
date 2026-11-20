package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionFallbackPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.Prompts;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.FallbackInvocationExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** {@code invokeWithSettings}: el perfil de evaluación llega tal cual al adaptador, por los dos caminos del
 * gateway (sin respaldos y con respaldos globales), y la respuesta se valida con el esquema del equipo. */
class ModelInvocationServiceExplicitSettingsTest {
  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final UUID DEPLOYMENT_ID = UUID.randomUUID();
  private static final InferenceSettings SETTINGS =
      new InferenceSettings("evaluator-profile-v3", 0d, null, null, 7L, true, 4096, "none");
  private static final String TEAM_JSON = "{\"schemaVersion\":\"team-1.0\",\"dimensions\":[]}";

  private final FunctionModelAssignmentPort configs = mock(FunctionModelAssignmentPort.class);
  private final ModelDeploymentPort deployments = mock(ModelDeploymentPort.class);
  private final ModelInvocationPort adapter = mock(ModelInvocationPort.class);

  @BeforeEach
  void setUp() {
    var deployment = new ModelDeploymentSummary(DEPLOYMENT_ID, "opencode", "deepseek-v4.1-flash", "1", "ENABLED");
    when(deployments.byId(DEPLOYMENT_ID)).thenReturn(Optional.of(deployment));
    when(deployments.credentialOf(any())).thenReturn(Optional.of(UUID.randomUUID()));
    when(configs.findConfiguration(ModelFunction.EVALUATOR))
        .thenReturn(Optional.of(new FunctionModelConfiguration(DEPLOYMENT_ID, true)));
  }

  private ResolvedModelInvocation invokedWith(ModelInvocationService service, String answer) {
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult(answer, "opencode", "deepseek-v4.1-flash"));

    var result = service.invokeWithSettings(ModelFunction.EVALUATOR, new Prompts("sistema", "usuario"),
        SETTINGS, TIMEOUT, List.of("clarity"));

    assertThat(result.text()).isEqualTo(answer);
    var captor = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter).invoke(captor.capture());
    return captor.getValue();
  }

  @Test
  void theExplicitSettingsReachTheAdapterThroughTheGateway() {
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, adapter, GatewayExecutor.disabled());

    var invocation = invokedWith(service, TEAM_JSON);

    assertThat(invocation.inference()).isEqualTo(SETTINGS);
    assertThat(invocation.request().function()).isEqualTo(ModelFunction.EVALUATOR);
    assertThat(invocation.request().systemPrompt()).isEqualTo("sistema");
    assertThat(invocation.request().userPrompt()).isEqualTo("usuario");
  }

  @Test
  void aFunctionWithoutModelFailsWithTheTypeThatTellsItIsNotAssignedNotACrash() {
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, adapter, GatewayExecutor.disabled());

    assertThatThrownBy(() -> service.invokeWithSettings(ModelFunction.EVALUATOR_B, new Prompts("s", "u"),
        SETTINGS, TIMEOUT, List.of("clarity")))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelNotAssignedException.class)
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException.class)
        .hasMessageContaining("evaluator_b no tiene modelo asignado");
  }

  @Test
  void aFunctionTheOrganizationTurnedOffIsAlsoNotAssignedForTheTeam() {
    when(configs.findConfiguration(ModelFunction.EVALUATOR_B))
        .thenReturn(Optional.of(new FunctionModelConfiguration(DEPLOYMENT_ID, false)));
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, adapter, GatewayExecutor.disabled());

    assertThatThrownBy(() -> service.invokeWithSettings(ModelFunction.EVALUATOR_B, new Prompts("s", "u"),
        SETTINGS, TIMEOUT, List.of("clarity")))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelNotAssignedException.class);
  }

  @Test
  void withGlobalFallbacksTheSettingsAlsoReachTheAdapter() {
    var fallbacks = mock(FunctionFallbackPort.class);
    var gateway = GatewayExecutor.disabled();
    var service = new ModelInvocationService(configs, deployments, List.of(adapter), gateway,
        Optional.empty(), Optional.of(fallbacks));

    var invocation = invokedWith(service, TEAM_JSON);

    assertThat(invocation.inference()).isEqualTo(SETTINGS);
    assertThat(FallbackInvocationExecutor.retries(ModelFunction.EVALUATOR)).isTrue();
  }

  @Test
  void aResponseThatIsNotAJsonObjectIsRejectedAsInvalidSoTheRunnerCanReplaceIt() {
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, adapter, GatewayExecutor.disabled());
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult("no es json", "opencode", "deepseek-v4.1-flash"));

    assertThatThrownBy(() -> service.invokeWithSettings(ModelFunction.EVALUATOR, new Prompts("s", "u"),
        SETTINGS, TIMEOUT, List.of("clarity"))).isInstanceOf(InvalidModelResponseException.class);
  }

  @Test
  void theFormerInvokeKeepsTheDecisionOfTheFunctionWithoutExplicitSettings() {
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, adapter, GatewayExecutor.disabled());
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(new ModelInvocationResult(
        "{\"clarity\":70,\"justification\":{\"clarity\":\"ok\"},\"confidence\":0.8}", "opencode", "x"));

    service.invoke(ModelFunction.EVALUATOR, "s", "u", TIMEOUT, List.of("clarity"));

    var captor = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter).invoke(captor.capture());
    assertThat(captor.getValue().inference()).isNull();
  }

  @Test
  void aPersonalKeyWithAnotherModelThanTheCertifiedOneGetsTheDefaultSettingsMarkedAsSuch() {
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, adapter, GatewayExecutor.disabled());
    var defaults = new InferenceSettings("evaluator-default-v3", 0d, null, null, 7L, true, 2048, null);
    var other = new ModelDeploymentSummary(UUID.randomUUID(), "openai", "gpt-otro", "1", "ENABLED");
    var assigned = new ModelDeploymentSummary(DEPLOYMENT_ID, "opencode", "deepseek-v4.1-flash", "1", "ENABLED");
    var extras = ModelInvocationService.InvocationExtras.withProfile(List.of("clarity"), SETTINGS, defaults);

    assertThat(service.inferenceForPersonal(ModelFunction.EVALUATOR, other, extras)).isEqualTo(defaults);
    assertThat(service.inferenceForPersonal(ModelFunction.EVALUATOR, assigned, extras)).isEqualTo(SETTINGS);
  }

  @Test
  void withoutDefaultSettingsOrWithoutExplicitOnesThePersonalKeyKeepsWhatItWasGiven() {
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, adapter, GatewayExecutor.disabled());
    var other = new ModelDeploymentSummary(UUID.randomUUID(), "openai", "gpt-otro", "1", "ENABLED");

    assertThat(service.inferenceForPersonal(ModelFunction.EVALUATOR, other,
        ModelInvocationService.InvocationExtras.withProfile(List.of("clarity"), SETTINGS, null))).isEqualTo(SETTINGS);
    assertThat(service.inferenceForPersonal(ModelFunction.EVALUATOR, other,
        ModelInvocationService.InvocationExtras.NONE)).isNull();
    assertThat(service.inferenceForPersonal(ModelFunction.EVALUATOR, other, null)).isNull();
  }

  @Test
  void aCertifiedDeploymentAnswersInsteadOfTheOneAssignedToTheFunction() {
    UUID certifiedId = UUID.randomUUID();
    when(deployments.byId(certifiedId)).thenReturn(Optional.of(
        new ModelDeploymentSummary(certifiedId, "openai-compatible", "gpt-6-luna", "1", "ENABLED")));
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, adapter, GatewayExecutor.disabled());
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult(TEAM_JSON, "openai-compatible", "gpt-6-luna"));

    service.invokeWithSettings(ModelFunction.EVALUATOR, new Prompts("s", "u"),
        new ModelInvocationService.ProfileSettings(SETTINGS, null, certifiedId), TIMEOUT, List.of("clarity"));

    var captor = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter).invoke(captor.capture());
    assertThat(captor.getValue().deployment().id()).isEqualTo(certifiedId);
    assertThat(captor.getValue().request().modelId()).isEqualTo("gpt-6-luna");
    assertThat(captor.getValue().inference()).isEqualTo(SETTINGS);
  }

  @Test
  void aCertifiedDeploymentThatNoLongerExistsOrIsDisabledFailsInsteadOfFallingToTheAssignedOne() {
    UUID gone = UUID.randomUUID();
    UUID disabled = UUID.randomUUID();
    when(deployments.byId(gone)).thenReturn(Optional.empty());
    when(deployments.byId(disabled)).thenReturn(Optional.of(
        new ModelDeploymentSummary(disabled, "openai-compatible", "gpt-6-luna", "1", "DISABLED")));
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, adapter, GatewayExecutor.disabled());

    for (UUID certified : List.of(gone, disabled)) {
      assertThatThrownBy(() -> service.invokeWithSettings(ModelFunction.EVALUATOR, new Prompts("s", "u"),
          new ModelInvocationService.ProfileSettings(SETTINGS, null, certified), TIMEOUT, List.of("clarity")))
          .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException.class)
          .isNotInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelNotAssignedException.class)
          .hasMessageContaining("certificado");
    }
    org.mockito.Mockito.verifyNoInteractions(adapter);
  }

  @Test
  void aCertifiedDeploymentHasNoGlobalFallback() {
    UUID certifiedId = UUID.randomUUID();
    when(deployments.byId(certifiedId)).thenReturn(Optional.of(
        new ModelDeploymentSummary(certifiedId, "openai-compatible", "gpt-6-luna", "1", "ENABLED")));
    var fallbacks = mock(FunctionFallbackPort.class);
    var service = new ModelInvocationService(configs, deployments, List.of(adapter), GatewayExecutor.disabled(),
        Optional.empty(), Optional.of(fallbacks));
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult(TEAM_JSON, "openai-compatible", "gpt-6-luna"));

    service.invokeWithSettings(ModelFunction.EVALUATOR, new Prompts("s", "u"),
        new ModelInvocationService.ProfileSettings(SETTINGS, null, certifiedId), TIMEOUT, List.of("clarity"));

    org.mockito.Mockito.verifyNoInteractions(fallbacks);
    var captor = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter).invoke(captor.capture());
    assertThat(captor.getValue().deployment().id()).isEqualTo(certifiedId);
  }

  @Test
  void aPersonalKeyIsComparedWithTheCertifiedDeploymentNotWithTheAssignedOne() {
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, adapter, GatewayExecutor.disabled());
    var defaults = new InferenceSettings("evaluator-default-v3", 0d, null, null, 7L, true, 2048, null);
    UUID certifiedId = UUID.randomUUID();
    var certified = new ModelDeploymentSummary(certifiedId, "openai", "gpt-6-luna", "1", "ENABLED");
    var assigned = new ModelDeploymentSummary(DEPLOYMENT_ID, "opencode", "deepseek-v4.1-flash", "1", "ENABLED");
    var extras = ModelInvocationService.InvocationExtras.withProfile(List.of("clarity"), SETTINGS, defaults)
        .pinnedTo(certifiedId);

    assertThat(service.inferenceForPersonal(ModelFunction.EVALUATOR, certified, extras)).isEqualTo(SETTINGS);
    assertThat(service.inferenceForPersonal(ModelFunction.EVALUATOR, assigned, extras)).isEqualTo(defaults);
  }

  @Test
  void withoutAnExplicitDeploymentTheProfileSettingsKeepTheAssignedOne() {
    assertThat(new ModelInvocationService.ProfileSettings(SETTINGS, null).deploymentId()).isNull();
  }
}
