package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Deployment;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.EmbeddingInputType;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DeploymentEmbeddingAdapterTest {
  private static final String MODEL = "multilingual-e5-base";

  private final ProviderCredentialRepository deployments = mock(ProviderCredentialRepository.class);
  private final ProviderInvocationGateway gateway = mock(ProviderInvocationGateway.class);
  private final DeploymentEmbeddingAdapter adapter =
      new DeploymentEmbeddingAdapter(deployments, gateway, Optional.of(new FakeEmbeddingAdapter()));
  private final UUID deploymentId = UUID.randomUUID();
  private final UUID credentialId = UUID.randomUUID();
  private final ModelDeploymentSummary onnx =
      new ModelDeploymentSummary(deploymentId, "onnx-local", MODEL, "1", "ENABLED");

  private void registered(String credentialState) {
    when(deployments.runtimeDeployment(deploymentId))
        .thenReturn(
            Optional.of(
                new Deployment(
                    new DeploymentIdentity(deploymentId, credentialId, "onnx-local", "local", MODEL),
                    new DeploymentStatus("ACTIVE", Instant.now(), null, null, Map.of()))));
    when(deployments.get(credentialId))
        .thenReturn(
            Optional.of(
                new Credential(
                    new CredentialIdentity(credentialId, "onnx-local", "local"),
                    new CredentialSecrets(new byte[] {}, new byte[] {}, ""),
                    new CredentialStatus(Map.of(), credentialState, Instant.now()))));
  }

  @Test
  void aQueryGoesToTheDeploymentProviderAsQuery() {
    registered("ACTIVE");
    when(gateway.embed(any(UUID.class), any(), argThat(request -> request.inputType() == EmbeddingInputType.QUERY
            && MODEL.equals(request.modelId()) && request.texts().equals(List.of("¿qué es?")))))
        .thenReturn(new ProviderEmbeddings(List.of(new float[768]), 3));

    var result = adapter.embedQuery(onnx, "¿qué es?");

    assertThat(result.vector()).hasSize(768);
    assertThat(result.provider()).isEqualTo("onnx-local");
    assertThat(result.model()).isEqualTo(MODEL);
  }

  @Test
  void chunksGoToTheDeploymentProviderAsDocuments() {
    registered("ACTIVE");
    when(gateway.embed(any(UUID.class), any(), argThat(request ->
            request.inputType() == EmbeddingInputType.DOCUMENT && request.texts().size() == 2)))
        .thenReturn(new ProviderEmbeddings(List.of(new float[768], new float[768]), 9));

    var results = adapter.embedDocuments(onnx, List.of("uno", "dos"));

    assertThat(results).hasSize(2).allSatisfy(result -> assertThat(result.model()).isEqualTo(MODEL));
  }

  @Test
  void theFakeProviderKeepsItsDeterministicVectorsWithoutTheGateway() {
    var fake = new ModelDeploymentSummary(deploymentId, "fake", "fake-embedding-768", "1", "ENABLED");

    var query = adapter.embedQuery(fake, "misma pregunta");
    var chunks = adapter.embedDocuments(fake, List.of("misma pregunta"));

    assertThat(query.vector()).hasSize(768).isEqualTo(chunks.get(0).vector());
    verifyNoInteractions(gateway, deployments);
  }

  @Test
  void aLeftoverFakeAssignmentFailsOutsideTheLabProfiles() {
    var withoutFake = new DeploymentEmbeddingAdapter(deployments, gateway, Optional.empty());
    var fake = new ModelDeploymentSummary(deploymentId, "fake", "fake-embedding-768", "1", "ENABLED");

    assertThatThrownBy(() -> withoutFake.embedQuery(fake, "x"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("solo existe con los perfiles dev/test");
    assertThatThrownBy(() -> withoutFake.embedDocuments(fake, List.of("x")))
        .isInstanceOf(IllegalStateException.class);
    verifyNoInteractions(gateway, deployments);
  }

  @Test
  void rejectsAProviderThatReturnsADifferentNumberOfVectors() {
    registered("ACTIVE");
    when(gateway.embed(any(UUID.class), any(), any())).thenReturn(new ProviderEmbeddings(List.of(new float[768]), 1));

    assertThatThrownBy(() -> adapter.embedDocuments(onnx, List.of("uno", "dos")))
        .isInstanceOf(InvalidEmbeddingException.class)
        .hasMessageContaining("1 vectores para 2 textos");
  }

  @Test
  void failsWhenTheDeploymentNoLongerExists() {
    when(deployments.runtimeDeployment(deploymentId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> adapter.embedQuery(onnx, "x"))
        .isInstanceOf(ModelUnavailableException.class)
        .hasMessageContaining("deployment resuelto");
  }

  @Test
  void failsWhenTheCredentialIsNotActive() {
    registered("REVOKED");

    assertThatThrownBy(() -> adapter.embedQuery(onnx, "x"))
        .isInstanceOf(ModelUnavailableException.class)
        .hasMessageContaining("credencial");
    verifyNoInteractions(gateway);
  }

  @Test
  void refusesToEmbedWithoutAResolvedDeployment() {
    assertThatThrownBy(() -> adapter.embed("x")).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> adapter.embedBatch(List.of("x")))
        .isInstanceOf(IllegalStateException.class);
    assertThat(adapter.provider()).isEqualTo("deployment-selected");
    assertThat(adapter.model()).isEqualTo("deployment-selected");
  }

  @Test
  void theCredentialIsLookedUpFromTheDeployment() {
    registered("ACTIVE");
    when(gateway.embed(
            any(UUID.class), argThat(credential -> credentialId.equals(credential.id())), eq(
                new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest(
                    MODEL, List.of("x"), EmbeddingInputType.QUERY))))
        .thenReturn(new ProviderEmbeddings(List.of(new float[768]), 1));

    assertThat(adapter.embedQuery(onnx, "x").vector()).hasSize(768);
  }

  /** #3951: los tokens que informa el proveedor son del lote: van en el primer resultado. */
  @Test
  void theBatchTokensReportedByTheProviderGoOnlyInTheFirstResult() {
    registered("ACTIVE");
    when(gateway.embed(any(UUID.class), any(), any()))
        .thenReturn(new ProviderEmbeddings(List.of(new float[768], new float[768]), 42));

    var results = adapter.embedDocuments(onnx, List.of("uno", "dos"));

    assertThat(results).extracting(EmbeddingResult::inputTokens).containsExactly(42, 0);
  }

  @Test
  void aHelpDeploymentThatIsNotInTheDatabaseIsUnavailableThroughTheOrganizationPort() {
    // Caracterización (no prueba el arreglo): sin fila este puerto falla, por eso ayuda no lo usa.
    when(deployments.runtimeDeployment(deploymentId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> adapter.embedQuery(onnx, "hola"))
        .isInstanceOf(ModelUnavailableException.class);
    verifyNoInteractions(gateway);
  }
}
