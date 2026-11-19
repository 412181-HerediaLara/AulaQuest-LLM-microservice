package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialAdminPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentEndpointCheckPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/** El catálogo enciende la cuenta de ChatGPT solo si el despliegue lo pide, y
 * el alta con API key la rechaza. */
class ChatGptCodexCatalogTest {
  private static final String CODEX_BASE_URL = "https://chatgpt.example/backend-api/codex";
  private static final String ORIGINATOR = "tpi-test";
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-14T12:00:00Z"), ZoneOffset.UTC);

  private static StudentKeyCatalog catalog(String admitted) {
    var catalog = new StudentKeyCatalog(admitted, "byok-v1", FakeByokModels.openAiAndGemini()
        .with("chatgpt-codex", "chatgpt-codex", null, RetentionClass.FORCED_NO_STORE), false,
        StudentKeySettingsFixtures.allOn());
    catalog.configureCodex(CODEX_BASE_URL, ORIGINATOR);
    return catalog;
  }

  private StudentAssistantKeyService service(StudentKeyCatalog catalog) {
    OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
    when(organizations.requireOrganizationId()).thenReturn(ORGANIZATION);
    when(organizations.organizationId()).thenReturn(Optional.of(ORGANIZATION));
    return new StudentAssistantKeyService(new StudentAssistantKeyService.Dependencies(catalog,
        mock(StudentAssistantKeyPort.class), mock(ProviderCredentialPort.class),
        mock(ProviderCredentialAdminPort.class), mock(ProviderCredentialAdminService.class),
        mock(ProviderSecretStorePort.class), mock(ProviderCatalogPort.class), organizations,
        mock(ChatGptCodexTokenRefresher.class), CLOCK, mock(StudentEndpointCheckPort.class),
        StudentKeySettingsFixtures.allOn()), mock(PlatformTransactionManager.class), 10, 5);
  }

  @Test
  void theCatalogAdmitsChatGptOnlyWhenTheDeploymentEnablesIt() {
    var disabled = catalog("openai,gemini,chatgpt-codex");
    assertThat(disabled.find(ORGANIZATION, "chatgpt-codex")).isPresent();
    assertThat(disabled.require(ORGANIZATION, "chatgpt-codex").label()).isEqualTo("ChatGPT (Codex)");
    assertThat(disabled.require(ORGANIZATION, "chatgpt-codex").providerKey()).isEqualTo("chatgpt-codex");
    assertThat(disabled.require(ORGANIZATION, "chatgpt-codex").configuration())
        .containsEntry("baseUrl", CODEX_BASE_URL)
        .containsEntry("originator", ORIGINATOR);
    assertThat(catalog("openai,gemini").find(ORGANIZATION, "chatgpt-codex")).isEmpty();
    assertThat(catalog("").find(ORGANIZATION, "chatgpt-codex")).isEmpty();
  }

  @Test
  void savingAnApiKeyForChatGptIsRejectedWith422() {
    var catalog = catalog("openai,gemini,chatgpt-codex");

    assertThatThrownBy(() -> service(catalog).save(STUDENT,
        new StudentAssistantKeyService.SaveCommand("chatgpt-codex", "sk-anything-1234567890", "byok-v1", true)))
        .isInstanceOfSatisfying(CodedException.class, failure -> assertThat(failure.httpStatus()).isEqualTo(422));
  }

  @Test
  void testingAVisibleApiKeyForChatGptIsRejectedWith422() {
    var catalog = catalog("openai,gemini,chatgpt-codex");

    assertThatThrownBy(() -> service(catalog).testNew(STUDENT, "chatgpt-codex", "sk-anything-1234567890"))
        .isInstanceOfSatisfying(CodedException.class, failure -> assertThat(failure.httpStatus()).isEqualTo(422));
  }

  @Test
  void testingTheStoredChatGptAccountForcesARealRefreshAndMarksItActive() {
    var fixture = new StoredAccount();
    when(fixture.refresher.refreshAfterUnauthorized(fixture.credential)).thenReturn(java.util.Map.of());

    long latency = fixture.service().testStored(STUDENT, "chatgpt-codex");

    assertThat(latency).isGreaterThanOrEqualTo(0L);
    org.mockito.Mockito.verify(fixture.refresher).refreshAfterUnauthorized(fixture.credential);
    org.mockito.Mockito.verify(fixture.refresher, org.mockito.Mockito.never()).refreshIfNeeded(fixture.credential);
    org.mockito.Mockito.verify(fixture.keys).markActive(fixture.credentialId);
  }

  @Test
  void aRevokedChatGptAccountIsMarkedFailingWhenItIsTested() {
    var fixture = new StoredAccount();
    when(fixture.refresher.refreshAfterUnauthorized(fixture.credential)).thenThrow(new ar.edu.utn.frc.tup.piv.llm
        .provider.spi.ProviderException("CHATGPT_CODEX_REFRESH_REJECTED", "rechazado", null,
        ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure.of(
            ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory.ACCESS_DENIED)));

    assertThatThrownBy(() -> fixture.service().testStored(STUDENT, "chatgpt-codex"))
        .isInstanceOf(StudentKeyException.class);
    org.mockito.Mockito.verify(fixture.keys).markFailing(org.mockito.ArgumentMatchers.eq(fixture.credentialId),
        org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any());
  }

  /** Una cuenta de ChatGPT guardada, con sus puertos simulados. */
  private final class StoredAccount {
    private final UUID credentialId = UUID.randomUUID();
    private final StudentAssistantKeyPort keys = mock(StudentAssistantKeyPort.class);
    private final ChatGptCodexTokenRefresher refresher = mock(ChatGptCodexTokenRefresher.class);
    private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
    private final ProviderCredentialPort.Credential credential = new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(credentialId, "chatgpt-codex", "ChatGPT", ORGANIZATION,
            "STUDENT"),
        new ProviderCredentialPort.CredentialSecrets(new byte[] {1}, new byte[] {2}, "ChatGPT", "codex/c", 1),
        new ProviderCredentialPort.CredentialStatus(java.util.Map.of(), "ACTIVE", CLOCK.instant(), null, null,
            STUDENT));

    StoredAccount() {
      var stored = new StudentAssistantKeyPort.StoredKey(UUID.randomUUID(), ORGANIZATION, STUDENT, "chatgpt-codex",
          credentialId, "ACTIVE", null, null, "byok-v1", null, null, null, null, "ChatGPT", 1, 0, 1, null);
      when(keys.find(ORGANIZATION, STUDENT, "chatgpt-codex")).thenReturn(Optional.of(stored));
      when(keys.consumeAction(any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(true);
      when(credentials.get(credentialId)).thenReturn(Optional.of(credential));
    }

    StudentAssistantKeyService service() {
      OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
      when(organizations.requireOrganizationId()).thenReturn(ORGANIZATION);
      when(organizations.organizationId()).thenReturn(Optional.of(ORGANIZATION));
      return new StudentAssistantKeyService(new StudentAssistantKeyService.Dependencies(
          catalog("openai,gemini,chatgpt-codex"), keys, credentials, mock(ProviderCredentialAdminPort.class),
          mock(ProviderCredentialAdminService.class), mock(ProviderSecretStorePort.class),
          mock(ProviderCatalogPort.class), organizations, refresher, CLOCK, mock(StudentEndpointCheckPort.class),
          StudentKeySettingsFixtures.allOn()),
          mock(PlatformTransactionManager.class), 10, 5);
    }
  }
}
