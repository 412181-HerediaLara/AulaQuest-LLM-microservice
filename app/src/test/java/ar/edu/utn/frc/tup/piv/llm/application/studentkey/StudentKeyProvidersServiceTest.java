package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.Origin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort.CatalogProvider;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class StudentKeyProvidersServiceTest {
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID ADMIN = UUID.randomUUID();

  private final ByokModelService models = mock(ByokModelService.class);
  private final StudentKeyCatalog catalog = mock(StudentKeyCatalog.class);
  private final StudentKeySettingsService settings = StudentKeySettingsFixtures.allOn();
  private final ByokProviderPort catalogProviders = mock(ByokProviderPort.class);
  private StudentKeyProvidersService service;

  @BeforeEach
  void wire() {
    var organizations = mock(OrganizationScopeContext.class);
    when(organizations.requireOrganizationId()).thenReturn(ORG);
    service = new StudentKeyProvidersService(models, catalog, settings, organizations, catalogProviders);
  }

  private static ByokModel model(String provider, boolean codeAgentEnabled) {
    return new ByokModel(UUID.randomUUID(), provider, provider + "-model", provider + "-model", false,
        codeAgentEnabled, new Origin("openai-compatible", "https://api.example.com/v1", "Label " + provider),
        Policy.defaults(RetentionClass.UNKNOWN));
  }

  @Test
  void listsEveryAllowedProviderWithCountsAndSwitch() {
    when(catalog.allowed(StudentKeyCatalog.CHATGPT_CODEX)).thenReturn(false);
    when(models.list()).thenReturn(List.of(model("openai", true), model("openai", false),
        model("anthropic", true), model("gemini", false), model("api-groq-com", true)));
    when(settings.providerOn(ORG, "openai")).thenReturn(false);
    when(settings.providerOn(ORG, "gemini")).thenReturn(true);
    when(settings.providerOn(ORG, "anthropic")).thenReturn(true);
    when(settings.providerOn(ORG, "api-groq-com")).thenReturn(true);

    assertThat(service.list()).containsExactly(
        new StudentKeyProvidersService.ProviderState("openai", "Label openai", false, 2, 1),
        new StudentKeyProvidersService.ProviderState("gemini", "Label gemini", true, 1, 0),
        new StudentKeyProvidersService.ProviderState("anthropic", "Label anthropic", true, 1, 1),
        new StudentKeyProvidersService.ProviderState("api-groq-com", "Label api-groq-com", true, 1, 1));
  }

  @Test
  void listsCodexWithoutModelsWhenAllowed() {
    when(catalog.allowed(StudentKeyCatalog.CHATGPT_CODEX)).thenReturn(true);
    when(models.list()).thenReturn(List.of(model("openai", true)));

    assertThat(service.list()).contains(new StudentKeyProvidersService.ProviderState(
        StudentKeyCatalog.CHATGPT_CODEX, "ChatGPT (Codex)", true, 0, 0));
  }

  @Test
  void unknownProviderIs404() {
    when(catalog.allowed(StudentKeyCatalog.CHATGPT_CODEX)).thenReturn(false);
    when(models.list()).thenReturn(List.of(model("openai", true)));

    assertThatThrownBy(() -> service.set("gemini", false, ADMIN)).isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void aProviderOnlyOfACourseIsListedAndCanBeSwitchedOff() {
    when(catalog.allowed(StudentKeyCatalog.CHATGPT_CODEX)).thenReturn(false);
    when(models.list()).thenReturn(List.of());
    when(catalogProviders.listAllActive(ORG)).thenReturn(List.of(new CatalogProvider(UUID.randomUUID(), ORG,
        UUID.randomUUID(), "llm-example-org", "Docente", "https://llm.example.org/v1", null, ADMIN,
        java.time.Instant.EPOCH)));
    when(settings.providerOn(ORG, "llm-example-org")).thenReturn(true);

    assertThat(service.list()).containsExactly(
        new StudentKeyProvidersService.ProviderState("llm-example-org", "Docente", true, 0, 0));
    assertThat(service.set("llm-example-org", false, ADMIN).enabled()).isFalse();
  }
}
