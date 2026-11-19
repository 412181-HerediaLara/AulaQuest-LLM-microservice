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
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** El evaluador B y el árbitro piden JSON, y su razonamiento y tope salen de su propia configuración. */
class LangChain4jModelAdapterEvaluationTeamTest {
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
    when(deployments.forId(deploymentId)).thenReturn(Optional.of(deployment));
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

  private ProviderInvocation sent(ModelFunction function) {
    var request = new ModelInvocationRequest(function, "system", "user", TIMEOUT, LUNA, false);
    adapter().invoke(new ResolvedModelInvocation(request,
        new ModelDeploymentSummary(deploymentId, "opencode-go", LUNA, "1", "ENABLED"), null, null, null, null));
    var captor = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), captor.capture());
    return captor.getValue();
  }

  @Test
  void evaluatorBThinksAtTheConfiguredEffortWithItsOwnCap() {
    var invocation = sent(ModelFunction.EVALUATOR_B);

    assertThat(invocation.settings().reasoningEffort()).isEqualTo("medium");
    assertThat(invocation.settings().maxOutputTokens()).isEqualTo(6000);
    assertThat(invocation.settings().structuredJson()).isTrue();
  }

  @Test
  void theArbiterAnswersWithoutReasoningAndWithItsOwnCap() {
    var invocation = sent(ModelFunction.EVALUATOR_ARBITER);

    assertThat(invocation.settings().reasoningEffort()).isEqualTo("none");
    assertThat(invocation.settings().maxOutputTokens()).isEqualTo(1500);
    assertThat(invocation.settings().structuredJson()).isTrue();
  }

  @Test
  void settingsNormalizeAndValidate() {
    var settings = new EvaluationTeamSettings(null, " MEDIUM ", 10, null, " ", 10);

    assertThat(settings.evaluatorBReasoningEffort()).isEqualTo("medium");
    assertThat(settings.arbiterReasoningEffort()).isNull();
    assertThat(EvaluationTeamSettings.unset().evaluatorBMaxOutputTokens()).isPositive();
    assertThat(EvaluationTeamSettings.unset().arbiterMaxOutputTokens()).isPositive();
    assertThatThrownBy(() -> new EvaluationTeamSettings(null, "max", 10, null, null, 10))
        .hasMessageContaining("llm.evaluation-team.evaluator-b.reasoning-effort");
    assertThatThrownBy(() -> new EvaluationTeamSettings(null, null, 10, null, "max", 10))
        .hasMessageContaining("llm.evaluation-team.arbiter.reasoning-effort");
    assertThatThrownBy(() -> new EvaluationTeamSettings(null, null, 0, null, null, 10))
        .hasMessageContaining("evaluator-b.max-output-tokens");
    assertThatThrownBy(() -> new EvaluationTeamSettings(null, null, 10, null, null, 0))
        .hasMessageContaining("arbiter.max-output-tokens");
  }
}
