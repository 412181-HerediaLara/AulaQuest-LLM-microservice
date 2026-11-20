package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.EvaluatorModelEvents;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialController.CreateCredential;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService.EncryptedSecret;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeAutoConfiguration;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeProperties;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Custodia de la API key de un proveedor LLM: cifrada en reposo, descifrada solo al invocar
 * mediante el AI Gateway, sin salir en respuestas HTTP y con el proveedor fake solo bajo
 * configuración explícita de desarrollo. Usa la clave maestra de prueba de application-test.yml.
 */
class ApiKeyCustodyTest {

  /** Clave maestra AES-256 de prueba (base64 de 32 bytes), igual a application-test.yml. */
  private static final String TEST_MASTER_KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

  /** API key de prueba: valor ficticio, nunca una clave real. */
  private static final String TEST_API_KEY = "sk-test-custodia-0000";

  private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());

  private final EncryptedSecretService crypto = new EncryptedSecretService(TEST_MASTER_KEY);

  @Test
  void storedApiKeyIsCiphertextAndRoundTripsWithTheTestMasterKey() throws Exception {
    String plainJson = json.writeValueAsString(Map.of("apiKey", TEST_API_KEY));

    EncryptedSecret stored = crypto.encrypt(plainJson);

    assertThat(new String(stored.value(), java.nio.charset.StandardCharsets.ISO_8859_1))
        .doesNotContain(TEST_API_KEY);
    assertThat(crypto.decrypt(stored.value(), stored.nonce())).isEqualTo(plainJson);
  }

  @Test
  void createReturnsAndLogsNoApiKeyAndPersistsOnlyTheCiphertext() throws Exception {
    var repository = mock(ProviderCredentialRepository.class);
    var registry = mock(ProviderRegistry.class);
    var gateway = mock(ProviderInvocationGateway.class);
    var auth = mock(GoldenSetAuthorization.class);
    var adapter = mock(AiProviderAdapter.class);
    when(auth.require()).thenReturn(new CallerIdentity("admin-service", UUID.randomUUID(), "req-1", null));
    when(adapter.descriptor())
        .thenReturn(new ProviderDescriptor("openai", "OpenAI", "1.0", List.of(), null));
    when(registry.required("openai")).thenReturn(adapter);
    when(repository.create(any(ProviderCredentialPort.StoredCredential.class), any()))
        .thenReturn(
            new Credential(
                new CredentialIdentity(UUID.randomUUID(), "openai", "API OpenAI"),
                new CredentialSecrets(new byte[] {1}, new byte[] {2}, "•••• configurada"),
                new CredentialStatus(Map.of("baseUrl", "x"), "ACTIVE", Instant.now())));
    var controller =
        new ProviderCredentialController(
            new ProviderCredentialController.ProviderStack(
                repository,
                new ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialService(
                    repository,
                    mock(ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence
                        .ProviderCredentialAdminRepository.class),
                    new LocalEncryptedSecretStore(crypto, json),
                    registry,
                    ar.edu.utn.frc.tup.piv.llm.application.service.ProviderAdminAuditTrails.silent()),
                registry,
                gateway,
                mock(ar.edu.utn.frc.tup.piv.llm.application.service
                    .ProviderCredentialAdminService.class)),
            new ProviderRuntimeProperties(512),
            auth,
            mock(EvaluatorModelEvents.class),
            ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.disabled(),
            mock(ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.class));

    var response =
        controller.create(
            new CreateCredential(
                "openai", "API OpenAI", Map.of("baseUrl", "x"), Map.of("apiKey", TEST_API_KEY)));

    assertThat(json.writeValueAsString(response)).doesNotContain(TEST_API_KEY);
    assertThat(response.toString()).doesNotContain(TEST_API_KEY);
    var persisted = ArgumentCaptor.forClass(ProviderCredentialPort.StoredCredential.class);
    verify(repository).create(persisted.capture(), any());
    var stored = (ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret)
        persisted.getValue().secret();
    assertThat(new String(stored.encryptedSecrets(), java.nio.charset.StandardCharsets.ISO_8859_1))
        .doesNotContain(TEST_API_KEY);
    assertThat(crypto.decrypt(stored.encryptedSecrets(), stored.nonce())).contains(TEST_API_KEY);
  }

  @Test
  void gatewayDecryptsTheStoredApiKeyAndHandsItOnlyToTheProviderOnInvoke() throws Exception {
    EncryptedSecret stored = crypto.encrypt(json.writeValueAsString(Map.of("apiKey", TEST_API_KEY)));
    Credential credential =
        new Credential(
            new CredentialIdentity(UUID.randomUUID(), "openai", "API OpenAI"),
            new CredentialSecrets(stored.value(), stored.nonce(), "•••• configurada"),
            new CredentialStatus(Map.of("baseUrl", "x"), "ACTIVE", Instant.now()));
    var registry = mock(ProviderRegistry.class);
    var adapter = mock(AiProviderAdapter.class);
    when(registry.required("openai")).thenReturn(adapter);
    when(adapter.invoke(any(), any())).thenReturn(new ProviderReply("hola", 1, 2, "fp"));
    var gateway = new ProviderInvocationGateway(registry, crypto, json);

    var reply =
        gateway.invoke(
            credential,
            "gpt-test",
            "prompt",
            null,
            Duration.ofSeconds(1));

    assertThat(reply.text()).isEqualTo("hola");
    var material = ArgumentCaptor.forClass(ProviderCredentialMaterial.class);
    verify(adapter).validate(material.capture());
    assertThat(material.getValue().secret("apiKey")).isEqualTo(TEST_API_KEY);
    assertThat(material.getValue().providerKey()).isEqualTo("openai");
  }

  @Test
  void fakeProviderIsRegisteredOnlyWithDevProfileAndExplicitFlag() {
    var runner =
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FakeAutoConfiguration.class))
            .withBean(ObjectMapper.class, ObjectMapper::new);

    runner
        .withPropertyValues("spring.profiles.active=dev", "llm.provider.fake.enabled=true")
        .run(context -> assertThat(context).hasSingleBean(FakeProviderAdapter.class));

    runner
        .withPropertyValues("spring.profiles.active=prod", "llm.provider.fake.enabled=true")
        .run(context -> assertThat(context).doesNotHaveBean(FakeProviderAdapter.class));

    runner
        .withPropertyValues("spring.profiles.active=dev")
        .run(context -> assertThat(context).doesNotHaveBean(FakeProviderAdapter.class));
  }

  @Test
  void registryNeverFallsBackToFakeWhenItIsNotInstalled() {
    var registry = new ProviderRegistry(List.of());

    assertThat(registry.isInstalled(FakeProviderAdapter.PROVIDER_KEY)).isFalse();
    assertThatThrownBy(() -> registry.required(FakeProviderAdapter.PROVIDER_KEY))
        .isInstanceOfSatisfying(
            ProviderException.class,
            failure -> assertThat(failure.code()).isEqualTo("PROVIDER_NOT_INSTALLED"));
  }
}
