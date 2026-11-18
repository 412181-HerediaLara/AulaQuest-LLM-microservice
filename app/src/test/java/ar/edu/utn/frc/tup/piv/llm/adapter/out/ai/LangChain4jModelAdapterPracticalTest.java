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

/** Output cap and sampling of the practical grader. */
class LangChain4jModelAdapterPracticalTest {
  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final String PROVIDER = "openai-compatible";
  private static final String MODEL = "deepseek-v4.1-flash";
  private static final ProviderCapabilities ALL = new ProviderCapabilities(
      true, true, true, true, true, true, false, true, true);
  private static final ProviderCapabilities NO_TEMPERATURE = new ProviderCapabilities(
      true, true, true, false, false, false, false, true, true);

  private final ProviderCredentialRepository deployments = mock(ProviderCredentialRepository.class);
  private final ProviderInvocationGateway gateway = mock(ProviderInvocationGateway.class);
  private final UUID deploymentId = UUID.randomUUID();

  private InferenceSettings sent(ModelFunction function, PracticalGraderSampling sampling, int practicalCap,
      ProviderCapabilities capabilities) {
    UUID credentialId = UUID.randomUUID();
    when(deployments.forId(deploymentId)).thenReturn(Optional.of(new Deployment(
        new DeploymentIdentity(deploymentId, credentialId, PROVIDER, "API", MODEL),
        new DeploymentStatus("ACTIVE", Instant.now(), null, null, Map.of()))));
    when(deployments.runtimeDeployment(deploymentId)).thenAnswer(call -> deployments.forId(deploymentId));
    when(deployments.get(credentialId)).thenReturn(Optional.of(new Credential(
        new CredentialIdentity(credentialId, PROVIDER, "API"), new CredentialSecrets(new byte[] {}, new byte[] {}, "m"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now()))));
    when(gateway.capabilitiesFor(PROVIDER, MODEL)).thenReturn(capabilities);
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("{}", 5, 7, "fp"));
    new LangChain4jModelAdapter(deployments, gateway, practicalCap, sampling).invoke(new ResolvedModelInvocation(
        new ModelInvocationRequest(function, "system", "user", TIMEOUT),
        new ModelDeploymentSummary(deploymentId, PROVIDER, MODEL, "1", "ENABLED")));
    var captured = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), captured.capture());
    return captured.getValue().settings();
  }

  @Test
  void practicalGraderUsesItsOwnOutputCap() {
    assertThat(sent(ModelFunction.PRACTICAL_GRADER, PracticalGraderSampling.NONE, 16_384, ALL).maxOutputTokens())
        .isEqualTo(16_384);
  }

  @Test
  void theEvaluatorKeepsItsOwnCap() {
    assertThat(sent(ModelFunction.EVALUATOR, PracticalGraderSampling.NONE, 16_384, ALL).maxOutputTokens())
        .isEqualTo(8192);
  }

  @Test
  void aNonPositivePracticalCapIsRejected() {
    assertThatThrownBy(() -> new LangChain4jModelAdapter(deployments, gateway, 0, PracticalGraderSampling.NONE))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("llm.inference.practical.max-output-tokens");
  }

  @Test
  void practicalGraderSendsTheConfiguredSampling() {
    var settings = sent(ModelFunction.PRACTICAL_GRADER, PracticalGraderSampling.DEFAULTS, 16_384, ALL);

    assertThat(settings.temperature()).isEqualTo(0.1);
    assertThat(settings.seed()).isEqualTo(7L);
    assertThat(settings.reasoningEffort()).isEqualTo("medium");
  }

  @Test
  void anExplicitlyBlankValueSendsNothing() {
    var sampling = PracticalGraderSampling.parse(" ", "", null);
    var settings = sent(ModelFunction.PRACTICAL_GRADER, sampling, 16_384, ALL);

    assertThat(settings.temperature()).isNull();
    assertThat(settings.seed()).isNull();
    assertThat(settings.reasoningEffort()).isNull();
  }

  @Test
  void otherFunctionsNeverReceiveThePracticalSampling() {
    var settings = sent(ModelFunction.TUTOR, PracticalGraderSampling.DEFAULTS, 16_384, ALL);

    assertThat(settings.temperature()).isNull();
    assertThat(settings.seed()).isNull();
    assertThat(settings.reasoningEffort()).isNull();
  }

  @Test
  void aModelWithoutTemperatureSupportDoesNotGetOne() {
    var settings = sent(ModelFunction.PRACTICAL_GRADER, PracticalGraderSampling.DEFAULTS, 16_384, NO_TEMPERATURE);

    assertThat(settings.temperature()).isNull();
    assertThat(settings.seed()).isNull();
    assertThat(settings.reasoningEffort()).isEqualTo("medium");
  }

  @Test
  void anInvalidSamplingStopsTheStartupWithAClearMessage() {
    assertThatThrownBy(() -> PracticalGraderSampling.parse("3", "7", "medium"))
        .hasMessageContaining("temperature");
    assertThatThrownBy(() -> PracticalGraderSampling.parse("0.1", "7", "extreme"))
        .hasMessageContaining("reasoning-effort");
    assertThatThrownBy(() -> PracticalGraderSampling.parse("abc", "7", "low"))
        .hasMessageContaining("must be numbers");
  }
}
