package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Deployment;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

/** Solo el copiloto de calibración pide el esfuerzo de razonamiento de su propiedad. */
class LangChain4jModelAdapterCopilotEffortTest {
  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final String DEEPSEEK = "deepseek-v4.1-flash";
  private static final String GPT_OSS = "openai/gpt-oss-20b";

  private final ProviderCredentialRepository deployments = mock(ProviderCredentialRepository.class);
  private final ProviderInvocationGateway gateway = mock(ProviderInvocationGateway.class);
  private final UUID deploymentId = UUID.randomUUID();

  private LangChain4jModelAdapter adapter(CopilotReasoningEffort effort, String model) {
    UUID credentialId = UUID.randomUUID();
    var deployment = new Deployment(
        new DeploymentIdentity(deploymentId, credentialId, "opencode-go", "API", model),
        new DeploymentStatus("ACTIVE", Instant.now(), null, null, Map.of()));
    when(deployments.runtimeDeployment(deploymentId)).thenReturn(Optional.of(deployment));
    when(deployments.runtimeDeployment(deploymentId)).thenReturn(Optional.of(deployment));
    when(deployments.get(credentialId)).thenReturn(Optional.of(new Credential(
        new CredentialIdentity(credentialId, "opencode-go", "API"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now()))));
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("{}", 1, 1, "fp"));
    return new LangChain4jModelAdapter(deployments, gateway, new OutputTokenCaps(2048, 2048, 8192, 1024, 2048, 2000),
        new ProviderRuntimeProperties(ProviderRuntimeProperties.FALLBACK_DEFAULT_MAX_OUTPUT_TOKENS), PracticalGraderSampling.NONE, effort);
  }

  private ProviderInvocation sent(LangChain4jModelAdapter adapter, ModelFunction function, String model) {
    var request = new ModelInvocationRequest(function, "system", "user", TIMEOUT, model, false);
    adapter.invoke(new ResolvedModelInvocation(request,
        new ModelDeploymentSummary(deploymentId, "opencode-go", model, "1", "ENABLED"), null, null, 1024, null));
    var captor = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), captor.capture());
    return captor.getValue();
  }

  @Test
  void theCopilotAsksForTheConfiguredEffort() {
    var invocation = sent(adapter(new CopilotReasoningEffort("none"), DEEPSEEK), ModelFunction.CALIBRATION_COPILOT, DEEPSEEK);

    assertThat(invocation.settings().reasoningEffort()).isEqualTo("none");
    assertThat(invocation.settings().maxOutputTokens()).isEqualTo(1024);
  }

  @ParameterizedTest
  @EnumSource(value = ModelFunction.class, names = "CALIBRATION_COPILOT", mode = EnumSource.Mode.EXCLUDE)
  void everyOtherFunctionSendsNothingToDeepseek(ModelFunction function) {
    var invocation = sent(adapter(new CopilotReasoningEffort("none"), DEEPSEEK), function, DEEPSEEK);

    assertThat(invocation.settings().reasoningEffort()).isNull();
  }

  @Test
  void theModeratorAsksForLowOnlyFromGptOss() {
    var effort = new CopilotReasoningEffort("none");
    var gptOss = sent(adapter(effort, GPT_OSS), ModelFunction.MODERATOR, GPT_OSS);

    assertThat(gptOss.settings().reasoningEffort()).isEqualTo("low");
  }

  @Test
  void anEmptyPropertySendsNothing() {
    var invocation = sent(adapter(new CopilotReasoningEffort("  "), DEEPSEEK), ModelFunction.CALIBRATION_COPILOT, DEEPSEEK);

    assertThat(invocation.settings().reasoningEffort()).isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"none", "low", "medium", "high", " HIGH "})
  void validValuesAreNormalized(String value) {
    assertThat(new CopilotReasoningEffort(value).value()).isEqualTo(value.trim().toLowerCase(java.util.Locale.ROOT));
  }

  @Test
  void anInvalidValueFailsAtStartup() {
    assertThatThrownBy(() -> new CopilotReasoningEffort("maximum"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("llm.calibration-copilot.reasoning-effort");
    assertThat(CopilotReasoningEffort.unset().value()).isNull();
  }
}
