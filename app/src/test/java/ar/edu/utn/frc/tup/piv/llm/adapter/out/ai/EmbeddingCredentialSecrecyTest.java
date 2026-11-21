package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Deployment;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.CredentialField;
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
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * LLM-EP09-H03 (#3946): la credencial del proveedor de embeddings sale del mecanismo que usan
 * todos los proveedores (secretos cifrados con LLM_CREDENTIALS_MASTER_KEY, descifrados solo en
 * {@link ProviderInvocationGateway}). Vault no existe todavía (SPIKE #3576 sin implementación). Acá
 * se prueba que la key nunca aparece en logs, excepciones ni en el mensaje que llega al cliente,
 * aunque el proveedor (o su librería HTTP) la meta en su error.
 */
@ExtendWith(OutputCaptureExtension.class)
class EmbeddingCredentialSecrecyTest {
  private static final String API_KEY = "sk-embeddings-super-secreta-123";
  private static final String MASTER_KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

  private final EncryptedSecretService crypto = new EncryptedSecretService(MASTER_KEY);
  private final UUID deploymentId = UUID.randomUUID();
  private final UUID credentialId = UUID.randomUUID();

  /** Proveedor que, como algunos SDK, mete la key en el mensaje y en la causa del error. */
  private static final class LeakyEmbeddingProvider implements AiProviderAdapter {
    @Override
    public ProviderDescriptor descriptor() {
      return new ProviderDescriptor(
          "leaky-embed", "Proveedor con errores verbosos", "1",
          List.of(new CredentialField("apiKey", "API key", true, true, "")),
          new ProviderCapabilities(false, false, false, false, false, false, false, false, false));
    }

    @Override
    public void validate(ProviderCredentialMaterial credential) {
      if (credential.secret("apiKey") == null) {
        throw new ProviderException("INVALID_CREDENTIAL", "apiKey es obligatoria");
      }
    }

    @Override
    public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
      return List.of();
    }

    @Override
    public ProviderReply invoke(ProviderCredentialMaterial credential, ProviderInvocation invocation) {
      throw new UnsupportedOperationException();
    }

    @Override
    public ProviderEmbeddings embed(
        ProviderCredentialMaterial credential, ProviderEmbeddingRequest request) {
      String key = credential.secret("apiKey");
      throw new ProviderException(
          "PROVIDER_HTTP_401",
          "401 Unauthorized calling https://api.example/v1/embeddings?key=" + key,
          new IllegalStateException("Authorization: Bearer " + key));
    }
  }

  private Credential credential(String secretsJson) {
    var encrypted = crypto.encrypt(secretsJson);
    return new Credential(
        new CredentialIdentity(credentialId, "leaky-embed", "embeddings"),
        new CredentialSecrets(encrypted.value(), encrypted.nonce(), "sk-****"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now()));
  }

  private EmbeddingInvocationService serviceWith(Credential credential) {
    var repository = mock(ProviderCredentialRepository.class);
    when(repository.runtimeDeployment(deploymentId))
        .thenReturn(
            Optional.of(
                new Deployment(
                    new DeploymentIdentity(
                        deploymentId, credentialId, "leaky-embed", "embeddings", "emb-1"),
                    new DeploymentStatus("ACTIVE", Instant.now(), null, null, Map.of()))));
    when(repository.get(credentialId)).thenReturn(Optional.of(credential));
    var gateway =
        new ProviderInvocationGateway(
            new ProviderRegistry(List.of(new LeakyEmbeddingProvider())), crypto, new ObjectMapper());
    var configs = mock(FunctionModelAssignmentPort.class);
    when(configs.findConfiguration(ModelFunction.EMBEDDING))
        .thenReturn(Optional.of(new FunctionModelConfiguration(deploymentId, true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(deploymentId))
        .thenReturn(
            Optional.of(
                new ModelDeploymentSummary(deploymentId, "leaky-embed", "emb-1", "1", "ENABLED")));
    return new EmbeddingInvocationService(
        configs,
        deployments,
        new DeploymentEmbeddingAdapter(repository, gateway, Optional.empty()));
  }

  private static String chainMessages(Throwable thrown) {
    StringBuilder all = new StringBuilder();
    for (Throwable t = thrown; t != null; t = t.getCause()) {
      all.append(t).append('\n');
      for (Throwable suppressed : t.getSuppressed()) {
        all.append(suppressed).append('\n');
      }
    }
    return all.toString();
  }

  @Test
  void theKeyNeverAppearsInExceptionsMessagesOrLogsEvenIfTheProviderEchoesIt(
      CapturedOutput output) {
    var service = serviceWith(credential("{\"apiKey\":\"" + API_KEY + "\"}"));

    Throwable thrown =
        org.assertj.core.api.Assertions.catchThrowable(
            () -> service.embed("¿qué es un AVL?", Duration.ofSeconds(1)));

    assertThat(thrown).isNotNull();
    assertThat(chainMessages(thrown)).doesNotContain(API_KEY, "Authorization", "https://api.example")
        .contains("El proveedor no pudo completar la operación");
    assertThat(thrown.getMessage()).doesNotContain(API_KEY);
    assertThat(output.getAll()).doesNotContain(API_KEY);
  }

  @Test
  void theRedactedProviderErrorKeepsItsStableCodeForTheClient() {
    var service = serviceWith(credential("{\"apiKey\":\"" + API_KEY + "\"}"));

    Throwable thrown =
        org.assertj.core.api.Assertions.catchThrowable(
            () -> service.embedBatch(List.of("uno", "dos"), Duration.ofSeconds(1)));

    ProviderException provider = null;
    for (Throwable t = thrown; t != null; t = t.getCause()) {
      if (t instanceof ProviderException p) {
        provider = p;
      }
    }
    assertThat(provider).isNotNull();
    assertThat(provider.code()).isEqualTo("PROVIDER_HTTP_401");
    assertThat(provider.getMessage()).isEqualTo("El proveedor no pudo completar la operación")
        .doesNotContain(API_KEY, "IllegalStateException");
    assertThat(provider.getCause()).isNull();
  }

  @Test
  void withoutTheSecretTheCallFailsExplicitlyWithoutShowingValues() {
    var service = serviceWith(credential("{}"));

    assertThatThrownBy(() -> service.embed("pregunta", Duration.ofSeconds(1)))
        .satisfies(thrown -> assertThat(chainMessages(thrown))
            .contains("El proveedor no pudo completar la operación")
            .doesNotContain("apiKey es obligatoria"));
  }

  @Test
  void theRedactedErrorKeepsTheFailureCategoryUsedForRetriesAndTheBreaker() {
    var failure =
        new ProviderException(
            "PROVIDER_HTTP_401",
            "denied for " + API_KEY,
            new IllegalStateException(API_KEY),
            ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure.of(
                ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory.ACCESS_DENIED));
    var material =
        new ProviderCredentialMaterial("leaky-embed", Map.of(), Map.of("apiKey", API_KEY));

    ProviderException redacted = ProviderInvocationGateway.redacted(failure, material);

    assertThat(redacted.category())
        .isEqualTo(ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory.ACCESS_DENIED);
    assertThat(redacted.code()).isEqualTo("PROVIDER_HTTP_401");
    assertThat(redacted.getMessage()).doesNotContain(API_KEY);
    assertThat(redacted.getCause()).isNull();
  }
}
