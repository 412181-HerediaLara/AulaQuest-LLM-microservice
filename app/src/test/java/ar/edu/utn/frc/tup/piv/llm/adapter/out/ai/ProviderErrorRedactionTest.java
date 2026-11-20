package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.EvaluatorModelEvents;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialController.ProviderStack;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Deployment;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentStatus;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeProperties;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.CredentialField;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Verifica que los errores del proveedor nunca llegan a la respuesta HTTP ni a logs.
 */
@ExtendWith(OutputCaptureExtension.class)
class ProviderErrorRedactionTest {
  private static final String SENTINEL = "sk-TEST-SENTINEL-123";
  private static final String MASTER_KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

  private static final class LeakyProvider implements AiProviderAdapter {
    @Override
    public ProviderDescriptor descriptor() {
      return new ProviderDescriptor(
          "leaky-test", "Leaky test provider", "1",
          List.of(new CredentialField("apiKey", "API key", true, true, "")),
          new ProviderCapabilities(true, true, true, false, false, false, false, false, false));
    }

    @Override
    public void validate(ProviderCredentialMaterial credential) {
      throw failure();
    }

    @Override
    public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
      return List.of();
    }

    @Override
    public ProviderReply invoke(ProviderCredentialMaterial credential, ProviderInvocation invocation) {
      throw failure();
    }

    @Override
    public ProviderReply stream(
        ProviderCredentialMaterial credential,
        ProviderInvocation invocation,
        java.util.function.Consumer<String> onDelta) {
      throw failure();
    }

    @Override
    public ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings embed(
        ProviderCredentialMaterial credential, ProviderEmbeddingRequest request) {
      throw failure();
    }

    private static ProviderException failure() {
      return new ProviderException(
          "PROVIDER_HTTP_401", "HTTP 401 Authorization: Bearer " + SENTINEL
              + " body={\"error\":\"invalid key " + SENTINEL + "\"}");
    }
  }

  @Test
  void redactsInvokeValidateAndStreamFailuresFromResponsesAndLogs(CapturedOutput output)
      throws Exception {
    var crypto = new EncryptedSecretService(MASTER_KEY);
    var encrypted = crypto.encrypt("{\"apiKey\":\"" + SENTINEL + "\"}");
    UUID credentialId = UUID.randomUUID();
    UUID deploymentId = UUID.randomUUID();
    Credential credential = new Credential(
        new CredentialIdentity(credentialId, "leaky-test", "characterization"),
        new CredentialSecrets(encrypted.value(), encrypted.nonce(), "sk-****"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now()));
    Deployment deployment = new Deployment(
        new DeploymentIdentity(deploymentId, credentialId, "leaky-test", "characterization", "m1"),
        new DeploymentStatus("ACTIVE", Instant.now(), 1, null, Map.of()));
    var repository = mock(ProviderCredentialRepository.class);
    when(repository.get(credentialId)).thenReturn(Optional.of(credential));
    when(repository.deployment(deploymentId)).thenReturn(Optional.of(deployment));
    when(repository.runtimeDeployment(deploymentId)).thenReturn(Optional.of(deployment));
    when(repository.inRequestOrganization(credentialId)).thenReturn(true);
    var adapter = new LeakyProvider();
    var gateway = new ProviderInvocationGateway(
        new ProviderRegistry(List.of(adapter)), crypto, new ObjectMapper());
    var auth = mock(GoldenSetAuthorization.class);
    when(auth.requirePermittedUser())
        .thenReturn(new CallerIdentity("admin", UUID.randomUUID(), "req-test", null));
    var controller = new ProviderCredentialController(
        new ProviderStack(repository,
            new ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialService(
                repository,
                mock(ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence
                    .ProviderCredentialAdminRepository.class),
                new LocalEncryptedSecretStore(crypto, new ObjectMapper()),
                new ProviderRegistry(List.of(adapter)),
                ar.edu.utn.frc.tup.piv.llm.application.service.ProviderAdminAuditTrails.silent()),
            new ProviderRegistry(List.of(adapter)), gateway,
            mock(ar.edu.utn.frc.tup.piv.llm.application.service
                .ProviderCredentialAdminService.class)),
        new ProviderRuntimeProperties(512),
        auth, mock(EvaluatorModelEvents.class), ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.disabled(),
        mock(ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.class));
    MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .setControllerAdvice(new ApiExceptionHandler())
        .build();

    MvcResult invokeResult = mvc.perform(post("/api/llm/admin/evaluator-models/{id}/chat", deploymentId)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"message\":\"hello\"}"))
        .andExpect(status().isUnprocessableEntity())
        .andReturn();
    String invokeBody = invokeResult.getResponse().getContentAsString();
    assertThat(invokeBody).contains("El proveedor no aceptó la configuración o la solicitud de IA.")
        .contains("PROVIDER_HTTP_401").doesNotContain(SENTINEL, "Authorization", "body=");
    assertThat(invokeResult.getResponse().getContentType()).contains("application/problem+json");

    MvcResult validateResult = mvc.perform(post("/api/llm/admin/provider-credentials")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"provider_key\":\"leaky-test\",\"display_name\":\"test\","
                + "\"configuration\":{},\"secrets\":{\"apiKey\":\"" + SENTINEL + "\"}}"))
        .andExpect(status().isUnprocessableEntity())
        .andReturn();
    String validateBody = validateResult.getResponse().getContentAsString();
    assertThat(validateBody).contains("El proveedor no aceptó la configuración o la solicitud de IA.")
        .contains("PROVIDER_HTTP_401").doesNotContain(SENTINEL, "Authorization", "body=");
    assertThat(validateResult.getResponse().getContentType()).contains("application/problem+json");

    MvcResult streamStart = mvc.perform(post("/api/llm/admin/evaluator-models/{id}/chat/stream", deploymentId)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"message\":\"hello\"}"))
        .andExpect(status().isOk())
        .andReturn();
    assertThat(awaitBody(streamStart))
        .contains("No se pudo completar la respuesta del proveedor.")
        .doesNotContain(SENTINEL);

    assertThat(output.getAll()).doesNotContain(SENTINEL, "Authorization", "body=");
  }

  // El cuerpo del stream lo escribe un hilo aparte: se espera a que aparezca (hasta 5 s).
  private static String awaitBody(MvcResult result) throws Exception {
    long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
    String body = result.getResponse().getContentAsString();
    while (body.isEmpty() && System.nanoTime() < deadline) {
      Thread.sleep(25);
      body = result.getResponse().getContentAsString();
    }
    return body;
  }

  @Test
  void returnsGenericDetailsForProviderClientServerTimeoutAndSafeMessages() {
    var material = new ProviderCredentialMaterial("leaky-test", Map.of(), Map.of("apiKey", SENTINEL));
    for (ProviderException failure : List.of(
        new ProviderException("PROVIDER_HTTP_401", "401 Authorization: " + SENTINEL),
        new ProviderException("PROVIDER_HTTP_503", "503 body=" + SENTINEL),
        new ProviderException("PROVIDER_TIMEOUT", "timeout body=" + SENTINEL),
        new ProviderException("PROVIDER_HTTP_400", "invalid request"))) {
      ProviderException safe = ProviderInvocationGateway.redacted(failure, material);
      assertThat(safe.code()).isEqualTo(failure.code());
      assertThat(safe.getMessage()).isEqualTo("El proveedor no pudo completar la operación")
          .doesNotContain(SENTINEL, "Authorization", "body=", "invalid request");
      assertThat(safe.getCause()).isNull();
    }
  }

  @Test
  void keepsTheSanitizedDiagnosticUnlessItContainsASecretOfTheCredential() {
    var material = new ProviderCredentialMaterial("leaky-test", Map.of(), Map.of("apiKey", SENTINEL));
    var clean = new ProviderException("PROVIDER_HTTP_413", "413", null,
        ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure.http(413), "type=tokens; code=rate_limit_exceeded");
    var leaking = new ProviderException("PROVIDER_HTTP_413", "413", null,
        ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure.http(413), "message=" + SENTINEL);

    var kept = ProviderInvocationGateway.redacted(new IllegalStateException(clean), material);
    var dropped = ProviderInvocationGateway.redacted(leaking, material);

    assertThat(kept.diagnostic()).isEqualTo("type=tokens; code=rate_limit_exceeded");
    assertThat(kept.metadata()).isEqualTo(clean.metadata());
    assertThat(dropped.diagnostic()).isNull();
    assertThat(ProviderInvocationGateway.redacted(clean, null).diagnostic()).isEqualTo(clean.diagnostic());
  }
}
