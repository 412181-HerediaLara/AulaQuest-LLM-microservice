package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.RuntimeChain;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.QueryTimeoutException;

/** La moderación social sigue a su asignación y, sin ella, a la configuración. */
@ExtendWith(OutputCaptureExtension.class)
class AssignedModerationClassifiersTest {

  private static final String SECRET = "gsk_synthetic_never_logged";
  private static final UUID GROQ = UUID.randomUUID();
  private static final UUID OPENAI = UUID.randomUUID();

  private final ModelCandidateChainPort chains = mock(ModelCandidateChainPort.class);
  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final ProviderSecretStorePort secrets = mock(ProviderSecretStorePort.class);
  private final AssignedModerationClassifiers assigned =
      new AssignedModerationClassifiers(chains, credentials, secrets, 5000, 5000);

  @Test
  void withoutAnAssignmentTheConfigurationRules() {
    when(chains.loadRuntime(ModelFunction.SOCIAL_MODERATION))
        .thenThrow(new IllegalStateException("La función no tiene modelo asignado"));

    assigned.loadAtStartup();

    assertThat(assigned.current()).isEmpty();
  }

  @Test
  void theUnassignedExceptionFromTheRepositoryReturnsToTheConfiguration() {
    when(chains.loadRuntime(ModelFunction.SOCIAL_MODERATION))
        .thenThrow(new FunctionModelNotAssignedException(ModelFunction.SOCIAL_MODERATION));

    assigned.refresh();

    assertThat(assigned.current()).isEmpty();
  }

  @Test
  void theSafeguardDecidesAndOmniBacksItUpWithTheirCalibratedProviderIds() {
    credential(GROQ, "https://api.groq.com/openai/v1", "ACTIVE");
    credential(OPENAI, "https://api.openai.com/v1/", "ACTIVE");
    chain(true, candidate(0, "openai/gpt-oss-safeguard-20b", "ENABLED", GROQ),
        candidate(1, "omni-moderation-latest", "ENABLED", OPENAI));

    assigned.refresh();

    assertThat(assigned.current()).hasValueSatisfying(list -> {
      assertThat(list).extracting(ModerationClassifierPort::providerId)
          .containsExactly("llama-guard", "omni-moderation");
      assertThat(list).extracting(c -> c.config().map(ProviderConfig::model).orElseThrow())
          .containsExactly("openai/gpt-oss-safeguard-20b", "omni-moderation-latest");
      AssignedClassifier safeguard = (AssignedClassifier) list.getFirst();
      assertThat(safeguard.target().provider()).isEqualTo("openai-compatible");
      assertThat(safeguard.target().model()).isEqualTo("openai/gpt-oss-safeguard-20b");
      assertThat(safeguard.target().deploymentId()).isNotNull();
      assertThat(safeguard.target().credential().id()).isEqualTo(GROQ);
    });
  }

  @Test
  void unusableCandidatesAreSkippedAndWithNoneLeftTheConfigurationRules(CapturedOutput output) {
    UUID inactive = UUID.randomUUID();
    UUID broken = UUID.randomUUID();
    credential(GROQ, "https://api.groq.com/openai/v1", "ACTIVE");
    credential(inactive, "https://api.openai.com/v1", "DISABLED");
    credential(broken, null, "ACTIVE");
    chain(true, candidate(0, "openai/gpt-oss-20b", "ENABLED", GROQ),
        candidate(1, "openai/gpt-oss-safeguard-20b", "DISABLED", GROQ),
        candidate(2, "omni-moderation-latest", "ENABLED", inactive),
        candidate(3, "omni-moderation-latest", "ENABLED", broken),
        candidate(4, "omni-moderation-latest", "ENABLED", UUID.randomUUID()));

    assigned.refresh();

    assertThat(assigned.current()).isEmpty();
    assertThat(output).contains("Ningún modelo asignado a la moderación social se pudo usar");
    assertThat(output).doesNotContain(SECRET);
  }

  @Test
  void aKeyThatCannotBeReadSkipsOnlyThatCandidate() {
    credential(GROQ, "https://api.groq.com/openai/v1", "ACTIVE");
    credential(OPENAI, "https://api.openai.com/v1", "ACTIVE");
    when(secrets.resolve(any())).thenReturn(Map.of("apiKey", SECRET)).thenReturn(Map.of());
    chain(true, candidate(0, "openai/gpt-oss-safeguard-20b", "ENABLED", GROQ),
        candidate(1, "omni-moderation-latest", "ENABLED", OPENAI));

    assigned.refresh();

    assertThat(assigned.current()).hasValueSatisfying(list ->
        assertThat(list).extracting(ModerationClassifierPort::providerId).containsExactly("llama-guard"));
  }

  @Test
  void aKeyGoneFromTheVaultSkipsOnlyThatCandidate() {
    credential(GROQ, "https://api.groq.com/openai/v1", "ACTIVE");
    credential(OPENAI, "https://api.openai.com/v1", "ACTIVE");
    when(secrets.resolve(any())).thenReturn(Map.of("apiKey", SECRET))
        .thenThrow(new IllegalStateException("La clave de la credencial no está en el Vault"));
    chain(true, candidate(0, "openai/gpt-oss-safeguard-20b", "ENABLED", GROQ),
        candidate(1, "omni-moderation-latest", "ENABLED", OPENAI));

    assigned.refresh();

    assertThat(assigned.current()).hasValueSatisfying(list ->
        assertThat(list).extracting(ModerationClassifierPort::providerId).containsExactly("llama-guard"));
  }

  @Test
  void anUnexpectedFailureAtStartupLeavesTheConfigurationAndDoesNotStopTheService() {
    when(chains.loadRuntime(ModelFunction.SOCIAL_MODERATION)).thenThrow(new NullPointerException("bug"));

    assigned.loadAtStartup();

    assertThat(assigned.current()).isEmpty();
  }

  @Test
  void aDisabledFunctionLeavesTheConfiguration() {
    credential(GROQ, "https://api.groq.com/openai/v1", "ACTIVE");
    chain(false, candidate(0, "openai/gpt-oss-safeguard-20b", "ENABLED", GROQ));

    assigned.refresh();

    assertThat(assigned.current()).isEmpty();
  }

  @Test
  void ifTheDatabaseDoesNotAnswerThePreviousAssignmentStays() {
    credential(GROQ, "https://api.groq.com/openai/v1", "ACTIVE");
    chain(true, candidate(0, "openai/gpt-oss-safeguard-20b", "ENABLED", GROQ));
    assigned.refresh();
    when(chains.loadRuntime(ModelFunction.SOCIAL_MODERATION)).thenThrow(new QueryTimeoutException("timeout"));

    assigned.refresh();

    assertThat(assigned.current()).hasValueSatisfying(list -> assertThat(list).hasSize(1));
  }

  @Test
  void ifTheSecretStoreDoesNotAnswerThePreviousAssignmentStays() {
    credential(GROQ, "https://api.groq.com/openai/v1", "ACTIVE");
    chain(true, candidate(0, "openai/gpt-oss-safeguard-20b", "ENABLED", GROQ));
    assigned.refresh();
    when(secrets.resolve(any())).thenThrow(new SecretStoreUnavailableException(new RuntimeException("vault")));

    assigned.refresh();

    assertThat(assigned.current()).hasValueSatisfying(list ->
        assertThat(list).extracting(ModerationClassifierPort::providerId).containsExactly("llama-guard"));
  }

  @Test
  void theClassifierUrlDropsTheOpenAiCompatibleVersion() {
    assertThat(AssignedModerationClassifiers.classifierBaseUrl(" https://api.groq.com/openai/v1/ "))
        .isEqualTo("https://api.groq.com/openai");
    assertThat(AssignedModerationClassifiers.classifierBaseUrl("https://api.openai.com"))
        .isEqualTo("https://api.openai.com");
    assertThatThrownBy(() -> AssignedModerationClassifiers.classifierBaseUrl(" "))
        .isInstanceOf(IllegalStateException.class);
  }

  private void chain(boolean enabled, ModelCandidate... candidates) {
    when(chains.loadRuntime(ModelFunction.SOCIAL_MODERATION))
        .thenReturn(new RuntimeChain(ModelFunction.SOCIAL_MODERATION, enabled, List.of(candidates)));
  }

  private static ModelCandidate candidate(int priority, String model, String state, UUID credential) {
    return new ModelCandidate(priority,
        new ModelDeploymentSummary(UUID.randomUUID(), "openai-compatible", model, null, state), credential);
  }

  private void credential(UUID id, String baseUrl, String state) {
    Map<String, String> configuration = baseUrl == null ? Map.of() : Map.of("baseUrl", baseUrl);
    when(credentials.get(id)).thenReturn(java.util.Optional.of(new Credential(
        new ProviderCredentialPort.CredentialIdentity(id, "openai-compatible", "proveedor"),
        new ProviderCredentialPort.CredentialSecrets(new byte[] {1}, new byte[] {2}, "gsk_...1234"),
        new ProviderCredentialPort.CredentialStatus(configuration, state, Instant.now()))));
    when(secrets.resolve(any())).thenReturn(Map.of("apiKey", SECRET));
  }
}
