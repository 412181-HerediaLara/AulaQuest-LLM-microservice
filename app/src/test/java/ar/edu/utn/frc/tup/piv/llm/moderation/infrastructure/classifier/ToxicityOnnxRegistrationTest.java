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
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModerationClassifierKind;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway.ModerationGatewayProviders;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** El servicio de toxicidad queda registrado como un tipo más de clasificador de moderación. */
@ExtendWith(OutputCaptureExtension.class)
class ToxicityOnnxRegistrationTest {

  private static final String SECRET_KEY = "sk-onnx-secret";
  private static final String MODEL = "Horizon-Labs/multilingual-toxicity-small";
  private static final String BASE_URL = "https://tpi-llm-toxicity.example.azurecontainerapps.io";
  private static final UUID CREDENTIAL_ID = UUID.randomUUID();

  private final ModelCandidateChainPort chains = mock(ModelCandidateChainPort.class);
  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final ProviderSecretStorePort secrets = mock(ProviderSecretStorePort.class);
  private final AssignedModerationClassifiers assigned =
      new AssignedModerationClassifiers(chains, credentials, secrets, 5000, 5000, 5000);

  @Test
  void theModelIdIsRecognisedAsItsOwnClassifierKind() {
    assertThat(ModerationClassifierKind.of(MODEL)).contains(ModerationClassifierKind.ONNX_TOXICITY);
    assertThat(ModerationClassifierKind.ONNX_TOXICITY.providerId()).isEqualTo("onnx-toxicity");
  }

  @Test
  void otherKindsAndPlainChatModelsAreNotAffected() {
    assertThat(ModerationClassifierKind.of("typesafe/jev-1.13")).contains(ModerationClassifierKind.JEV);
    assertThat(ModerationClassifierKind.of("openai/gpt-oss-safeguard-20b"))
        .contains(ModerationClassifierKind.SAFEGUARD);
    assertThat(ModerationClassifierKind.of("omni-moderation-latest"))
        .contains(ModerationClassifierKind.OPENAI_MODERATION);
    assertThat(ModerationClassifierKind.of("openai/gpt-oss-20b")).isEmpty();
    assertThat(ModerationClassifierKind.of("some-toxicity-chat-model")).isEmpty();
  }

  @Test
  void theGatewayKeepsItsOwnBreakerCostAndUsageKeys() {
    assertThat(ModerationGatewayProviders.keyOf("onnx-toxicity")).isEqualTo("onnx-toxicity-moderation");
    assertThat(ModerationGatewayProviders.knownProviders()).contains("onnx-toxicity");
    assertThat(ModerationGatewayProviders.keyOf("onnx-toxicity", ModelFunction.SOCIAL_MODERATION_QUEUE))
        .isEqualTo("onnx-toxicity-moderation-queue");
    assertThat(ModerationGatewayProviders.keyOf("onnx-toxicity", ModelFunction.SOCIAL_MODERATION_BATCH))
        .isEqualTo("onnx-toxicity-moderation-batch");
  }

  @Test
  void anAssignedDeploymentBuildsTheToxicityClassifier() {
    credential(BASE_URL + "/", "ACTIVE", SECRET_KEY);
    chain(candidate(MODEL, "ENABLED"));

    assigned.refresh();

    assertThat(assigned.current()).hasValueSatisfying(list -> {
      assertThat(list).hasSize(1);
      ModerationClassifierPort classifier = list.getFirst();
      assertThat(classifier.providerId()).isEqualTo("onnx-toxicity");
      assertThat(classifier.config()).hasValueSatisfying(config -> {
        assertThat(config.provider()).isEqualTo("onnx-toxicity");
        assertThat(config.model()).isEqualTo(MODEL);
      });
    });
  }

  @Test
  void aDeploymentWithoutApiKeyIsSkippedAndTheKeyNeverAppearsInTheLog(CapturedOutput output) {
    credential(BASE_URL, "ACTIVE", null);
    chain(candidate(MODEL, "ENABLED"));

    assigned.refresh();

    assertThat(assigned.current()).isEmpty();
    assertThat(output).contains("no se pudo preparar el deployment").doesNotContain(SECRET_KEY);
  }

  @Test
  void aDeploymentWithoutBaseUrlIsSkipped(CapturedOutput output) {
    credential(null, "ACTIVE", SECRET_KEY);
    chain(candidate(MODEL, "ENABLED"));

    assigned.refresh();

    assertThat(assigned.current()).isEmpty();
    assertThat(output).doesNotContain(SECRET_KEY);
  }

  private void chain(ModelCandidate... candidates) {
    when(chains.loadRuntime(ModelFunction.SOCIAL_MODERATION))
        .thenReturn(new RuntimeChain(ModelFunction.SOCIAL_MODERATION, true, List.of(candidates)));
  }

  private static ModelCandidate candidate(String model, String state) {
    return new ModelCandidate(
        0,
        new ModelDeploymentSummary(UUID.randomUUID(), "openai-compatible", model, null, state),
        CREDENTIAL_ID);
  }

  private void credential(String baseUrl, String state, String apiKey) {
    Map<String, String> configuration = baseUrl == null ? Map.of() : Map.of("baseUrl", baseUrl);
    when(credentials.get(CREDENTIAL_ID)).thenReturn(Optional.of(new Credential(
        new ProviderCredentialPort.CredentialIdentity(CREDENTIAL_ID, "openai-compatible", "onnx"),
        new ProviderCredentialPort.CredentialSecrets(new byte[] {1}, new byte[] {2}, "h_onnx"),
        new ProviderCredentialPort.CredentialStatus(configuration, state, Instant.now()))));
    when(secrets.resolve(any())).thenReturn(apiKey == null ? Map.of() : Map.of("apiKey", apiKey));
  }

  @Test
  void aMisspelledScoreModeOrFloorDoesNotPreventBuildingTheAssignment() {
    var tolerant = new AssignedModerationClassifiers(chains, credentials, secrets, 5000, 5000, 5000);
    tolerant.setToxicityOnnxConfig(new ToxicityOnnxConfig(5000, "CATEGORY-MAX", "0.1O", null));
    credential(BASE_URL, "ACTIVE", SECRET_KEY);
    chain(candidate(MODEL, "ENABLED"));

    tolerant.refresh();

    assertThat(tolerant.current()).hasValueSatisfying(list -> assertThat(list.getFirst().config())
        .hasValueSatisfying(config -> assertThat(config.fingerprint()).isEqualTo("CATEGORY_MAX|0.1")));
  }
}
