package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
        .with("chatgpt-codex", "chatgpt-codex", null, RetentionClass.FORCED_NO_STORE), false);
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
        mock(ChatGptCodexTokenRefresher.class), CLOCK, mock(StudentEndpointCheckPort.class)), mock(PlatformTransactionManager.class), 10, 5);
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
}
