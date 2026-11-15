package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Catálogo BYOK de Codex: alta y baja solo para ese proveedor, validaciones del
 * identificador y conflictos. */
class ByokCodexCatalogServiceTest {
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final String CODEX = "chatgpt-codex";

  private final ByokModelPort models = mock(ByokModelPort.class);
  private final StudentKeyCatalog catalog = mock(StudentKeyCatalog.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final ByokModelService service = new ByokModelService(models, catalog, organizations,
      Clock.fixed(Instant.parse("2026-11-14T12:00:00Z"), ZoneOffset.UTC));

  @BeforeEach
  void wire() {
    when(organizations.requireOrganizationId()).thenReturn(ORGANIZATION);
    when(catalog.admittedIds()).thenReturn(List.of("openai", "gemini", CODEX));
  }

  @Test
  void addsAValidCodexModelWithoutASystemCredential() {
    ByokModel created = new ByokModel(DEPLOYMENT, CODEX, "gpt-5.6-luna", "gpt-5.6-luna", false, false);
    when(models.catalogModelExists(ORGANIZATION, "gpt-5.6-luna")).thenReturn(false);
    when(models.addCatalogModel(ORGANIZATION, "gpt-5.6-luna")).thenReturn(created);

    assertThat(service.addCatalogModel(CODEX, "  gpt-5.6-luna  ")).isEqualTo(created);
    verify(models).addCatalogModel(ORGANIZATION, "gpt-5.6-luna");
  }

  @Test
  void anotherProviderIsUnprocessable() {
    assertThatThrownBy(() -> service.addCatalogModel("openai", "gpt-5"))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.httpStatus()).isEqualTo(422));
    verify(models, never()).addCatalogModel(any(), anyString());
  }

  @Test
  void theModelIdMustBePresentAndWellFormed() {
    assertUnprocessable(null);
    assertUnprocessable("   ");
    assertUnprocessable("x".repeat(161));
    assertUnprocessable("gpt 5.6");
    assertUnprocessable("gpt/5.6");
    verify(models, never()).addCatalogModel(any(), anyString());
  }

  @Test
  void aDuplicateIsAConflict() {
    when(models.catalogModelExists(ORGANIZATION, "gpt-5.6-luna")).thenReturn(true);

    assertThatThrownBy(() -> service.addCatalogModel(CODEX, "gpt-5.6-luna"))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          assertThat(failure.code()).isEqualTo(CatalogCodes.CONFLICT);
          assertThat(failure.httpStatus()).isEqualTo(409);
        });
    verify(models, never()).addCatalogModel(any(), anyString());
  }

  @Test
  void removingAnUnknownModelIsNotFound() {
    when(models.catalogModel(ORGANIZATION, DEPLOYMENT)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.removeCatalogModel(DEPLOYMENT))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(models, never()).removeCatalogModel(any(), any());
  }

  @Test
  void removingACatalogModelDeletesIt() {
    when(models.catalogModel(ORGANIZATION, DEPLOYMENT))
        .thenReturn(Optional.of(new ByokModel(DEPLOYMENT, CODEX, "gpt-5.6-luna", "gpt-5.6-luna", false, false)));
    when(models.removeCatalogModel(ORGANIZATION, DEPLOYMENT)).thenReturn(true);

    service.removeCatalogModel(DEPLOYMENT);

    verify(models).removeCatalogModel(ORGANIZATION, DEPLOYMENT);
  }

  private void assertUnprocessable(String modelId) {
    assertThatThrownBy(() -> service.addCatalogModel(CODEX, modelId))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.httpStatus()).isEqualTo(422));
  }
}
