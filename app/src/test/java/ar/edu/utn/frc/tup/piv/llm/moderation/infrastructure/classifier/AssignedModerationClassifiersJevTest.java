package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.RuntimeChain;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Pruebas para la integración y construcción de clasificadores Jev en {@link AssignedModerationClassifiers}. */
@ExtendWith(OutputCaptureExtension.class)
class AssignedModerationClassifiersJevTest {

  private static final String SECRET_KEY = "sk-openrouter-jev-secret";
  private static final UUID CREDENTIAL_ID = UUID.randomUUID();
  private static final String JEV_MODEL = "typesafe/jev-1.13";

  private final ModelCandidateChainPort chains = mock(ModelCandidateChainPort.class);
  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final ProviderSecretStorePort secrets = mock(ProviderSecretStorePort.class);
  private final AssignedModerationClassifiers assigned =
      new AssignedModerationClassifiers(chains, credentials, secrets, 5000, 5000, 5000);

  @Test
  void jevCandidateWithActiveCredentialProducesClassifierWithJevProviderId() {
    credential(CREDENTIAL_ID, "https://openrouter.ai/api/v1", "ACTIVE", SECRET_KEY);
    chain(true, candidate(0, JEV_MODEL, "ENABLED", CREDENTIAL_ID));

    assigned.refresh();

    assertThat(assigned.current()).hasValueSatisfying(list -> {
      assertThat(list).hasSize(1);
      ModerationClassifierPort classifier = list.getFirst();
      assertThat(classifier.providerId()).isEqualTo("jev");
      assertThat(classifier.config()).hasValueSatisfying(cfg -> {
        assertThat(cfg.provider()).isEqualTo("jev");
        assertThat(cfg.model()).isEqualTo(JEV_MODEL);
      });
    });
  }

  @Test
  void jevCandidateWithoutApiKeyIsSkippedWithWarning(CapturedOutput output) {
    credential(CREDENTIAL_ID, "https://openrouter.ai/api/v1", "ACTIVE", null);
    chain(true, candidate(0, JEV_MODEL, "ENABLED", CREDENTIAL_ID));

    assigned.refresh();

    assertThat(assigned.current()).isEmpty();
    assertThat(output).contains("no se pudo preparar el deployment");
    assertThat(output).doesNotContain(SECRET_KEY);
  }

  @Test
  void jevCandidateWithBlankApiKeyIsSkippedWithWarning(CapturedOutput output) {
    credential(CREDENTIAL_ID, "https://openrouter.ai/api/v1", "ACTIVE", "   ");
    chain(true, candidate(0, JEV_MODEL, "ENABLED", CREDENTIAL_ID));

    assigned.refresh();

    assertThat(assigned.current()).isEmpty();
    assertThat(output).contains("no se pudo preparar el deployment");
  }

  private void chain(boolean enabled, ModelCandidate... candidates) {
    when(chains.loadRuntime(ModelFunction.SOCIAL_MODERATION))
        .thenReturn(new RuntimeChain(ModelFunction.SOCIAL_MODERATION, enabled, List.of(candidates)));
  }

  private static ModelCandidate candidate(int priority, String model, String state, UUID credential) {
    return new ModelCandidate(
        priority,
        new ModelDeploymentSummary(UUID.randomUUID(), "openai-compatible", model, null, state),
        credential);
  }

  private void credential(UUID id, String baseUrl, String state, String apiKey) {
    Map<String, String> configuration = baseUrl == null ? Map.of() : Map.of("baseUrl", baseUrl);
    when(credentials.get(id)).thenReturn(java.util.Optional.of(new Credential(
        new ProviderCredentialPort.CredentialIdentity(id, "openai-compatible", "openrouter"),
        new ProviderCredentialPort.CredentialSecrets(new byte[] {1}, new byte[] {2}, "h_openrouter"),
        new ProviderCredentialPort.CredentialStatus(configuration, state, Instant.now()))));
    if (apiKey != null) {
      when(secrets.resolve(any())).thenReturn(Map.of("apiKey", apiKey));
    } else {
      when(secrets.resolve(any())).thenReturn(Map.of());
    }
  }
}
