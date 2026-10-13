package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Credential;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.EmbeddingInputType;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class ProviderInvocationGatewayTest {

  private static Credential credential() {
    return new Credential(
        new CredentialIdentity(UUID.randomUUID(), "openai", "API"),
        new CredentialSecrets(new byte[] {1}, new byte[] {2}, "mask"),
        new CredentialStatus(Map.of("baseUrl", "x"), "ACTIVE", Instant.now()));
  }

  @Test
  void invokeDecryptsValidatesAndDelegatesToTheAdapter() {
    var registry = mock(ProviderRegistry.class);
    var secrets = mock(EncryptedSecretService.class);
    var adapter = mock(AiProviderAdapter.class);
    Credential credential = credential();
    when(registry.required("openai")).thenReturn(adapter);
    when(secrets.decrypt(credential.encryptedSecrets(), credential.nonce()))
        .thenReturn("{\"apiKey\":\"k\"}");
    when(adapter.invoke(any(), any())).thenReturn(new ProviderReply("hola", 1, 2, "fp"));
    var gateway = new ProviderInvocationGateway(registry, secrets, new ObjectMapper());

    var reply =
        gateway.invoke(
            credential,
            "gpt",
            "prompt",
            new InferenceSettings("v2", null, null, null, null, false, 512),
            Duration.ofSeconds(30));

    assertThat(reply.text()).isEqualTo("hola");
    verify(adapter).validate(any(ProviderCredentialMaterial.class));
    verify(adapter)
        .invoke(
            any(ProviderCredentialMaterial.class),
            org.mockito.ArgumentMatchers.argThat(
                invocation -> "gpt".equals(((ProviderInvocation) invocation).modelId())));
  }

  @Test
  void streamForwardsTheDeltaConsumerToTheAdapter() {
    var registry = mock(ProviderRegistry.class);
    var secrets = mock(EncryptedSecretService.class);
    var adapter = mock(AiProviderAdapter.class);
    Credential credential = credential();
    when(registry.required("openai")).thenReturn(adapter);
    when(secrets.decrypt(credential.encryptedSecrets(), credential.nonce()))
        .thenReturn("{\"apiKey\":\"k\"}");
    when(adapter.stream(any(), any(), any())).thenReturn(new ProviderReply("hola", 1, 2, "fp"));
    var gateway = new ProviderInvocationGateway(registry, secrets, new ObjectMapper());

    var reply =
        gateway.stream(
            credential,
            new ProviderInvocationGateway.StreamInvocation(
                "gpt",
                "prompt",
                new InferenceSettings("v2", null, null, null, null, false, 512),
                Duration.ofSeconds(30)),
            mock(Consumer.class));

    assertThat(reply.text()).isEqualTo("hola");
    verify(adapter).stream(
        any(ProviderCredentialMaterial.class), any(ProviderInvocation.class), any(Consumer.class));
  }

  @Test
  void embedDecryptsValidatesAndDelegatesToTheAdapter() {
    var registry = mock(ProviderRegistry.class);
    var secrets = mock(EncryptedSecretService.class);
    var adapter = mock(AiProviderAdapter.class);
    Credential credential = credential();
    when(registry.required("openai")).thenReturn(adapter);
    when(secrets.decrypt(credential.encryptedSecrets(), credential.nonce())).thenReturn("{}");
    var request = new ProviderEmbeddingRequest("emb", List.of("hola"), EmbeddingInputType.QUERY);
    when(adapter.embed(any(), org.mockito.ArgumentMatchers.eq(request)))
        .thenReturn(new ProviderEmbeddings(List.of(new float[768]), 2));
    var gateway = new ProviderInvocationGateway(registry, secrets, new ObjectMapper());

    var reply = gateway.embed(credential, request);

    assertThat(reply.vectors()).singleElement().satisfies(v -> assertThat(v).hasSize(768));
    verify(adapter).validate(any(ProviderCredentialMaterial.class));
  }

  @Test
  void providersWithoutEmbeddingsRejectTheOperationByDefault() {
    var registry = mock(ProviderRegistry.class);
    var secrets = mock(EncryptedSecretService.class);
    Credential credential = credential();
    when(registry.required("openai")).thenReturn(new TextOnlyAdapter());
    when(secrets.decrypt(credential.encryptedSecrets(), credential.nonce())).thenReturn("{}");
    var gateway = new ProviderInvocationGateway(registry, secrets, new ObjectMapper());
    var request = new ProviderEmbeddingRequest("gpt", List.of("hola"), EmbeddingInputType.QUERY);

    assertThatThrownBy(() -> gateway.embed(credential, request))
        .isInstanceOf(ProviderException.class)
        .hasMessageContaining("text-only no genera embeddings")
        .extracting(error -> ((ProviderException) error).code())
        .isEqualTo("UNSUPPORTED_OPERATION");
  }

  /** Proveedor que solo genera texto: no sobrescribe {@code embed}. */
  private static final class TextOnlyAdapter implements AiProviderAdapter {
    @Override
    public ProviderDescriptor descriptor() {
      return new ProviderDescriptor(
          "text-only", "Solo texto", "1", List.of(),
          new ProviderCapabilities(false, false, false, false, false, false, false, false));
    }

    @Override
    public void validate(ProviderCredentialMaterial credential) {
      // acepta cualquier credencial
    }

    @Override
    public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
      return List.of();
    }

    @Override
    public ProviderReply invoke(ProviderCredentialMaterial credential, ProviderInvocation invocation) {
      return new ProviderReply("", 0, 0, null);
    }
  }

  @Test
  void materialBuildsDecryptedShortLivedCredentials() {
    var registry = mock(ProviderRegistry.class);
    var secrets = mock(EncryptedSecretService.class);
    Credential credential = credential();
    when(secrets.decrypt(credential.encryptedSecrets(), credential.nonce()))
        .thenReturn("{\"apiKey\":\"k\"}");
    var gateway = new ProviderInvocationGateway(registry, secrets, new ObjectMapper());

    var material = gateway.material(credential);

    assertThat(material.providerKey()).isEqualTo("openai");
    assertThat(material.secret("apiKey")).isEqualTo("k");
    assertThat(material.configuration("baseUrl")).isEqualTo("x");
  }

  @Test
  void materialFailsWhenTheDecryptedSecretsAreNotValidJson() {
    var registry = mock(ProviderRegistry.class);
    var secrets = mock(EncryptedSecretService.class);
    Credential credential = credential();
    when(secrets.decrypt(credential.encryptedSecrets(), credential.nonce())).thenReturn("not-json");
    var gateway = new ProviderInvocationGateway(registry, secrets, new ObjectMapper());

    assertThatThrownBy(() -> gateway.material(credential))
        .isInstanceOf(ProviderException.class)
        .hasMessageContaining("No se pudo preparar la credencial");
  }

  @Test
  void materialFailsWhenDecryptionThrows() {
    var registry = mock(ProviderRegistry.class);
    var secrets = mock(EncryptedSecretService.class);
    Credential credential = credential();
    when(secrets.decrypt(credential.encryptedSecrets(), credential.nonce()))
        .thenThrow(new IllegalStateException("boom"));
    var gateway = new ProviderInvocationGateway(registry, secrets, new ObjectMapper());

    assertThatThrownBy(() -> gateway.material(credential))
        .isInstanceOf(ProviderException.class)
        .hasMessageContaining("No se pudo preparar la credencial");
  }
}
