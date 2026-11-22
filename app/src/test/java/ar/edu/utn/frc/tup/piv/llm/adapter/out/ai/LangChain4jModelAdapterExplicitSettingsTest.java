package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Deployment;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentStatus;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.EvaluationTeamSettings;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** El perfil de evaluación de la calibración llega tal cual al proveedor, salvo lo que el modelo declara no aceptar. */
class LangChain4jModelAdapterExplicitSettingsTest {
  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final String LUNA = "gpt-6-luna";

  private final ProviderCredentialRepository deployments = mock(ProviderCredentialRepository.class);
  private final ProviderInvocationGateway gateway = mock(ProviderInvocationGateway.class);
  private final UUID deploymentId = UUID.randomUUID();

  private LangChain4jModelAdapter adapter() {
    UUID credentialId = UUID.randomUUID();
    var deployment = new Deployment(
        new DeploymentIdentity(deploymentId, credentialId, "opencode-go", "API", LUNA),
        new DeploymentStatus("ACTIVE", Instant.now(), null, null, Map.of()));
    when(deployments.runtimeDeployment(deploymentId)).thenReturn(Optional.of(deployment));
    when(deployments.runtimeDeployment(deploymentId)).thenReturn(Optional.of(deployment));
    when(deployments.get(credentialId)).thenReturn(Optional.of(new Credential(
        new CredentialIdentity(credentialId, "opencode-go", "API"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now()))));
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("{}", 1, 1, "fp"));
    var team = new EvaluationTeamSettings("gpt-6-luna", "medium", 6000, "qwen3.8-flash", "none", 1500);
    return new LangChain4jModelAdapter(deployments, gateway, new OutputTokenCaps(2048, 2048, 8192, 1024, 2048, 2000),
        new ProviderRuntimeProperties(ProviderRuntimeProperties.FALLBACK_DEFAULT_MAX_OUTPUT_TOKENS),
        PracticalGraderSampling.NONE, CopilotReasoningEffort.unset(), team);
  }

  private static final InferenceSettings PROFILE =
      new InferenceSettings("evaluator-profile-v3", 0d, 1d, null, 7L, true, 4096, "none");

  private ProviderInvocation sent(InferenceSettings explicit) {
    var request = new ModelInvocationRequest(ModelFunction.EVALUATOR, "system", "user", TIMEOUT, LUNA, false);
    var invocation = new ResolvedModelInvocation(request,
        new ModelDeploymentSummary(deploymentId, "opencode-go", LUNA, "1", "ENABLED"), null, null, null, null)
        .withInference(explicit);
    adapter().invoke(invocation);
    var captor = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), captor.capture());
    return captor.getValue();
  }

  @Test
  void theProfileSettingsReplaceWhatTheFunctionWouldDecideOnItsOwn() {
    var sent = sent(PROFILE);

    assertThat(sent.settings()).isEqualTo(PROFILE);
  }

  @Test
  void withoutExplicitSettingsTheEvaluatorKeepsItsOwnCapAndNoReasoning() {
    var sent = sent(null);

    assertThat(sent.settings().maxOutputTokens()).isEqualTo(2048);
    assertThat(sent.settings().reasoningEffort()).isNull();
    assertThat(sent.settings().temperature()).isNull();
  }

  @Test
  void aModelThatDeclaresNoTemperatureNorSeedDoesNotReceiveThem() {
    when(gateway.capabilitiesFor("opencode-go", LUNA)).thenReturn(
        new ProviderCapabilities(true, false, true, false, false, false, false, false, false));

    var sent = sent(PROFILE);

    assertThat(sent.settings().temperature()).isNull();
    assertThat(sent.settings().topP()).isNull();
    assertThat(sent.settings().seed()).isNull();
    assertThat(sent.settings().maxOutputTokens()).isEqualTo(4096);
    assertThat(sent.settings().reasoningEffort()).isEqualTo("none");
  }

  @Test
  void aModelThatAcceptsThemReceivesTemperatureAndSeed() {
    when(gateway.capabilitiesFor("opencode-go", LUNA)).thenReturn(
        new ProviderCapabilities(true, false, true, true, true, true, false, false, false));

    var sent = sent(PROFILE);

    assertThat(sent.settings().temperature()).isEqualTo(0d);
    assertThat(sent.settings().seed()).isEqualTo(7L);
  }

  @Test
  void aModelThatDeclaresNoStructuredJsonDoesNotReceiveIt() {
    when(gateway.capabilitiesFor("opencode-go", LUNA)).thenReturn(
        new ProviderCapabilities(true, false, false, true, true, true, false, false, false));

    assertThat(sent(PROFILE).settings().structuredJson()).isFalse();
  }

  @Test
  void aModelThatDeclaresStructuredJsonReceivesIt() {
    when(gateway.capabilitiesFor("opencode-go", LUNA)).thenReturn(
        new ProviderCapabilities(true, false, true, true, true, true, false, false, false));

    var sent = sent(PROFILE);

    assertThat(sent.settings().structuredJson()).isTrue();
    assertThat(sent.settings().topP()).isEqualTo(1d);
  }
}
