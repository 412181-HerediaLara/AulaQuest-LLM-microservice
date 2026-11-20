package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialController.CreateDeployment;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.LocalEncryptedSecretStore;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderInvocationGateway;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialAdminRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ProviderCredentialControllerJevTest {

  private ProviderCredentialRepository repository;
  private ProviderInvocationGateway gateway;
  private GoldenSetAuthorization auth;
  private ProviderCredentialController controller;

  @BeforeEach
  void setUp() {
    repository = mock(ProviderCredentialRepository.class);
    when(repository.inRequestOrganization(org.mockito.ArgumentMatchers.any())).thenReturn(true);
    gateway = mock(ProviderInvocationGateway.class);
    auth = mock(GoldenSetAuthorization.class);
    ProviderRegistry registry = mock(ProviderRegistry.class);
    EncryptedSecretService crypto = mock(EncryptedSecretService.class);
    var adminRepo = mock(ProviderCredentialAdminRepository.class);
    var adminService = mock(ProviderCredentialAdminService.class);
    var events = mock(EvaluatorModelEvents.class);
    var fundsService = mock(AiCredentialFundsService.class);

    when(auth.require())
        .thenReturn(new CallerIdentity("admin-service", UUID.randomUUID(), "req-1", null));

    var credService = new ProviderCredentialService(
        repository, adminRepo, new LocalEncryptedSecretStore(crypto, new ObjectMapper()), registry,
        ar.edu.utn.frc.tup.piv.llm.application.service.ProviderAdminAuditTrails.silent());

    controller = new ProviderCredentialController(
        new ProviderCredentialController.ProviderStack(repository, credService, registry, gateway, adminService),
        new ProviderRuntimeProperties(512),
        auth,
        events,
        GatewayExecutor.disabled(),
        fundsService);
  }

  private Credential activeCredential(UUID id) {
    return new Credential(
        new CredentialIdentity(id, "openrouter", "OpenRouter"),
        new CredentialSecrets(new byte[] {1}, new byte[] {2}, "•••• total"),
        new CredentialStatus(Map.of("baseUrl", "https://openrouter.ai/api/v1"), "ACTIVE", Instant.now()));
  }

  @Test
  void testModelWithJevThrowsDeploymentKindMismatchWithoutCallingGateway() {
    UUID id = UUID.randomUUID();
    when(repository.get(id)).thenReturn(Optional.of(activeCredential(id)));

    assertThatThrownBy(() -> controller.testModel(id, new CreateDeployment("typesafe/jev-1.13", 1)))
        .isInstanceOf(CodedException.class)
        .satisfies(error -> {
          var coded = (CodedException) error;
          assertThat(coded.code()).isEqualTo(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH);
          assertThat(coded.getMessage())
              .isEqualTo("Jev es un modelo de decisiones y no responde chat: probalo con «Probar conexión» o asignándolo al clasificador");
          assertThat(coded.params()).containsEntry("modelId", "typesafe/jev-1.13");
          assertThat(coded.params()).containsEntry("expectedKind", "chat");
        });

    verifyNoInteractions(gateway);
    assertThat(LlmErrorCode.valueOf(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH).status())
        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
  }

  @Test
  void testModelWithJevHandlesTrimmedInput() {
    UUID id = UUID.randomUUID();
    when(repository.get(id)).thenReturn(Optional.of(activeCredential(id)));

    assertThatThrownBy(() -> controller.testModel(id, new CreateDeployment("  typesafe/jev-1.13  ", 1)))
        .isInstanceOf(CodedException.class)
        .satisfies(error -> {
          var coded = (CodedException) error;
          assertThat(coded.code()).isEqualTo(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH);
          assertThat(coded.params()).containsEntry("modelId", "typesafe/jev-1.13");
        });

    verifyNoInteractions(gateway);
  }
}
