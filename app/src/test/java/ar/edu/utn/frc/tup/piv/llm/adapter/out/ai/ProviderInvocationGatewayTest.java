package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostSession;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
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
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import java.net.ConnectException;

class ProviderInvocationGatewayTest {

  @Test
  void stageTimersRecordExactlyTheRealCredentialValidationAndProviderBoundaries() {
    var registry = mock(ProviderRegistry.class);
    var secrets = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.class);
    var adapter = mock(AiProviderAdapter.class);
    var credential = credential();
    var meters = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
    when(registry.required(credential.providerKey())).thenReturn(adapter);
    when(secrets.resolve(any())).thenReturn(Map.of("apiKey", "synthetic-private"));
    when(adapter.invoke(any(), any())).thenReturn(new ProviderReply("valid", 1, 1, null));
    var gateway = new ProviderInvocationGateway(registry, secrets, null, null, meters, null);
    gateway.invoke(credential, new ProviderInvocation("model", "synthetic", null, Duration.ofSeconds(1)));
    for (String stage : List.of("credential", "preparation", "provider")) {
      assertThat(meters.get("llm.gateway.invocation.stage").tag("stage", stage).timer().count()).isEqualTo(1);
    }
    assertThat(meters.getMeters().stream().flatMap(meter -> meter.getId().getTags().stream())
        .map(io.micrometer.core.instrument.Tag::getValue)).doesNotContain("synthetic-private", credential.id().toString());
  }

  @Test
  void administrativeReopeningRequiresANonEmptyRealInference() {
    var registry = mock(ProviderRegistry.class);
    var secrets = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.class);
    var state = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort.class);
    var credentials = mock(ProviderCredentialPort.class);
    var adapter = mock(AiProviderAdapter.class);
    var credential = credential();
    when(credentials.get(credential.id())).thenReturn(java.util.Optional.of(credential));
    when(state.suspension(any())).thenReturn(java.util.Optional.of(UUID.randomUUID()));
    when(registry.required(credential.providerKey())).thenReturn(adapter);
    when(secrets.resolve(any())).thenReturn(Map.of("apiKey", "synthetic-private"));
    when(adapter.invoke(any(), any())).thenReturn(new ProviderReply("", 0, 0, null));
    var availability = new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialEconomicAvailability(
        true, state, credentials);
    var gateway = new ProviderInvocationGateway(registry, secrets, null, availability);
    var actor = ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity.ofUser(UUID.randomUUID(), "request", "trace");
    assertThatThrownBy(() -> gateway.administrativeProbe(credential,
        new ProviderInvocation("model", "synthetic", null, Duration.ofSeconds(1)), actor)).isInstanceOf(ProviderException.class);
    org.mockito.Mockito.verify(state, org.mockito.Mockito.never()).reopen(any(), any(), any());
  }

  @Test
  void legacyNullSettingsStillReachTheProviderButProtectedCallsRequireAnExplicitOutputBound() {
    var reply = new ProviderReply("synthetic", 1, 2, null);
    var calls = new java.util.concurrent.atomic.AtomicInteger();
    java.util.function.Supplier<ProviderReply> dispatch = () -> {
      calls.incrementAndGet();
      return reply;
    };
    assertThat(PhysicalProviderCall.chat(null, credential(), "synthetic", "synthetic", null, dispatch)).isSameAs(reply);
    var session = new ProviderCostSession(mock(ProviderCostLedgerPort.class),
        new ProviderCostLedgerPort.Claim(UUID.randomUUID(), UUID.randomUUID()), Instant.now().plusSeconds(30));
    ProviderCostScope.with(session, () -> {
      assertThatThrownBy(() -> PhysicalProviderCall.chat(null, credential(), "synthetic", "synthetic", null, dispatch))
          .isInstanceOf(EconomicFailure.class);
      return true;
    });
    assertThat(calls.get()).isEqualTo(1);
    assertThatThrownBy(session::throwIfRejected).isInstanceOf(EconomicFailure.class);
    assertThat(ProviderCostScope.current()).isNull();
  }

  private static Credential credential() {
    return new Credential(
        new CredentialIdentity(UUID.randomUUID(), "openai", "API"),
        new CredentialSecrets(new byte[] {1}, new byte[] {2}, "mask"),
        new CredentialStatus(Map.of("baseUrl", "x"), "ACTIVE", Instant.now()));
  }

  @Test
  void aVaultOutageIsReportedAsTheKeyStoreAndNotAsTheProvider() {
    var registry = mock(ProviderRegistry.class);
    var store = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.class);
    var adapter = mock(AiProviderAdapter.class);
    Credential credential = credential();
    when(registry.required("openai")).thenReturn(adapter);
    when(store.resolve(any())).thenThrow(new ar.edu.utn.frc.tup.piv.llm.application.exception
        .SecretStoreUnavailableException(new IllegalStateException("vault sellado")));
    var gateway = new ProviderInvocationGateway(registry, store);

    org.assertj.core.api.Assertions.assertThatThrownBy(() -> gateway.material(credential))
        .isInstanceOfSatisfying(ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException.class,
            e -> org.assertj.core.api.Assertions.assertThat(e.code()).isEqualTo("SECRET_STORE_UNAVAILABLE"));
    org.mockito.Mockito.verifyNoInteractions(adapter);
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
  void deploymentAwareInvocationPersistsTheReportedFingerprintAfterSuccess() {
    var registry = mock(ProviderRegistry.class);
    var secrets = mock(EncryptedSecretService.class);
    var observations = mock(DeploymentVerificationPort.class);
    var adapter = mock(AiProviderAdapter.class);
    Credential credential = credential();
    UUID deploymentId = UUID.randomUUID();
    when(registry.required("openai")).thenReturn(adapter);
    when(secrets.decrypt(credential.encryptedSecrets(), credential.nonce())).thenReturn("{}");
    when(adapter.invoke(any(), any())).thenReturn(new ProviderReply("ok", 1, 1, "fp-live"));
    var gateway = new ProviderInvocationGateway(registry, secrets, new ObjectMapper(), observations);

    ProviderReply reply = gateway.invoke(deploymentId, credential,
        new ProviderInvocation("gpt", "prompt",
            new InferenceSettings("v2", null, null, null, null, false, 32), Duration.ofSeconds(1)));

    assertThat(reply.providerFingerprint()).isEqualTo("fp-live");
    verify(observations).recordObservation(deploymentId, "fp-live");
  }

  @Test
  void invokeRedactsUnexpectedRuntimeExceptionsFromTheProvider() {
    var registry = mock(ProviderRegistry.class);
    var secrets = mock(EncryptedSecretService.class);
    var adapter = mock(AiProviderAdapter.class);
    Credential credential = credential();
    when(registry.required("openai")).thenReturn(adapter);
    when(secrets.decrypt(credential.encryptedSecrets(), credential.nonce())).thenReturn("{}");
    when(adapter.invoke(any(), any())).thenThrow(new IllegalStateException("Authorization: secret"));
    var gateway = new ProviderInvocationGateway(registry, secrets, new ObjectMapper());

    assertThatThrownBy(() -> gateway.invoke(
        credential, "gpt", "prompt", new InferenceSettings("v2", null, null, null, null, false, 512),
        Duration.ofSeconds(30)))
        .isInstanceOf(ProviderException.class)
        .hasMessage("El proveedor no pudo completar la operación")
        .hasMessageNotContaining("secret");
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
  void deploymentAwareStreamPersistsFingerprintAfterCompletion() {
    var registry = mock(ProviderRegistry.class);
    var secrets = mock(EncryptedSecretService.class);
    var observations = mock(DeploymentVerificationPort.class);
    var adapter = mock(AiProviderAdapter.class);
    Credential credential = credential();
    UUID deploymentId = UUID.randomUUID();
    when(registry.required("openai")).thenReturn(adapter);
    when(secrets.decrypt(credential.encryptedSecrets(), credential.nonce())).thenReturn("{}");
    when(adapter.stream(any(), any(), any())).thenReturn(new ProviderReply("ok", 1, 1, "fp-stream"));
    var gateway = new ProviderInvocationGateway(registry, secrets, new ObjectMapper(), observations);

    gateway.stream(deploymentId, credential, new ProviderInvocationGateway.StreamInvocation(
        "gpt", "prompt", new InferenceSettings("v2", null, null, null, null, false, 32),
        Duration.ofSeconds(1)), mock(Consumer.class));

    verify(observations).recordObservation(deploymentId, "fp-stream");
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

  @Test
  void redactsUnexpectedRuntimeFailuresAndKeepsStructuredProviderStatus() {
    var raw = HttpClientErrorException.create(
        HttpStatus.TOO_MANY_REQUESTS, "rate limited", new HttpHeaders(),
        "Authorization: secret".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);

    var safe = ProviderInvocationGateway.redacted(raw, null);

    assertThat(safe.getMessage()).doesNotContain("secret").isEqualTo("El proveedor no pudo completar la operación");
    assertThat(safe.code()).isEqualTo("PROVIDER_HTTP_429");
    assertThat(safe.metadata().httpStatus()).isEqualTo(429);
  }

  @Test
  void redactsUnexpectedConnectionFailuresWithoutLosingTheirCategory() {
    var safe = ProviderInvocationGateway.redacted(
        new IllegalStateException("Authorization: secret", new ConnectException("secret host")), null);

    assertThat(safe.getMessage()).doesNotContain("secret");
    assertThat(safe.code()).isEqualTo("PROVIDER_CONNECTION_FAILED");
    assertThat(safe.metadata().category()).isEqualTo(
        ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory.TRANSPORT_FAILURE);
  }

  /** Proveedor que solo genera texto: no sobrescribe {@code embed}. */
  private static final class TextOnlyAdapter implements AiProviderAdapter {
    @Override
    public ProviderDescriptor descriptor() {
      return new ProviderDescriptor(
          "text-only", "Solo texto", "1", List.of(),
          new ProviderCapabilities(false, false, false, false, false, false, false, false, false));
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
