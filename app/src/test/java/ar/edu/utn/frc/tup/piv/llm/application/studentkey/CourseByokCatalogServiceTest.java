package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.Origin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort.CatalogProvider;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentKeySettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.ProviderDraft;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Catálogo del curso: el permiso del profesor y que cada baja sea de su curso;
 * las validaciones son de {@link ByokProviderService}. */
class CourseByokCatalogServiceTest {
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final ProviderDraft DRAFT = new ProviderDraft("groq", null, null);

  private final ByokProviderService catalog = mock(ByokProviderService.class);
  private final ByokProviderPort providers = mock(ByokProviderPort.class);
  private final ByokModelPort models = mock(ByokModelPort.class);
  private final StudentKeySettingsPort settings = mock(StudentKeySettingsPort.class);
  private final CourseStudentKeyPolicyPort policies = mock(CourseStudentKeyPolicyPort.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final CourseByokCatalogService service =
      new CourseByokCatalogService(catalog, providers, models, settings, policies, organizations);

  @BeforeEach
  void wire() {
    when(organizations.requireOrganizationId()).thenReturn(ORG);
  }

  @Test
  void viewJoinsTheSwitchTheKnownListAndWhatTheCourseSees() {
    when(settings.teachersCanAdd(ORG)).thenReturn(true);
    when(providers.listForCourse(ORG, COURSE)).thenReturn(List.of(provider(COURSE)));
    when(models.listCourse(ORG, COURSE)).thenReturn(List.of(model(UUID.randomUUID())));

    var view = service.view(COURSE);

    assertThat(view.teachersCanAdd()).isTrue();
    assertThat(view.providers()).hasSize(1);
    assertThat(view.models()).hasSize(1);
  }

  @Test
  void addsDelegateToTheSharedRules() {
    CatalogProvider created = provider(COURSE);
    ByokModel model = model(UUID.randomUUID());
    when(catalog.createProvider(ORG, COURSE, DRAFT, ACTOR)).thenReturn(created);
    when(catalog.addModel(ORG, COURSE, new ByokProviderService.NewModel("api-groq-com", "m", true), ACTOR)).thenReturn(model);

    assertThat(service.addProvider(COURSE, DRAFT, ACTOR)).isEqualTo(created);
    assertThat(service.addModel(COURSE, "api-groq-com", "m", true, ACTOR)).isEqualTo(model);
  }

  @Test
  void removesOnlyTheProvidersOfTheCourseEvenWithTheSwitchOff() {
    CatalogProvider own = provider(COURSE);
    when(providers.find(ORG, own.id())).thenReturn(Optional.of(own));

    service.removeProvider(COURSE, own.id());

    verify(catalog).removeProvider(ORG, COURSE, own.id());
    verify(policies).unpin(ORG, COURSE, List.of());
  }

  @Test
  void aProviderOfTheOrganizationOfAnotherCourseOrMissingIsNotFound() {
    CatalogProvider org = provider(null);
    CatalogProvider other = provider(UUID.randomUUID());
    when(providers.find(ORG, org.id())).thenReturn(Optional.of(org));
    when(providers.find(ORG, other.id())).thenReturn(Optional.of(other));

    for (UUID id : List.of(org.id(), other.id(), UUID.randomUUID())) {
      assertThatThrownBy(() -> service.removeProvider(COURSE, id)).isInstanceOf(ResourceNotFoundException.class);
    }
    verify(catalog, never()).removeProvider(any(), any(), any());
  }

  @Test
  void removesOnlyTheModelsOfTheCourse() {
    UUID mine = UUID.randomUUID();
    when(models.listCourse(ORG, COURSE)).thenReturn(List.of(model(mine)));

    service.removeModel(COURSE, mine);

    verify(catalog).removeModel(ORG, COURSE, mine);
    verify(policies).unpin(ORG, COURSE, List.of(mine));
    assertThatThrownBy(() -> service.removeModel(COURSE, UUID.randomUUID()))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void removingAProviderUnpinsOnlyItsModelsFromTheCourse() {
    CatalogProvider own = provider(COURSE);
    UUID mine = UUID.randomUUID();
    when(providers.find(ORG, own.id())).thenReturn(Optional.of(own));
    when(models.listCourse(ORG, COURSE)).thenReturn(List.of(model(mine),
        new ByokModel(UUID.randomUUID(), "api-other-com", "m", "m", false, true,
            new Origin("openai-compatible", "https://api.other.com", "Other"), Policy.defaults(RetentionClass.UNKNOWN))));

    service.removeProvider(COURSE, own.id());

    verify(policies).unpin(ORG, COURSE, List.of(mine));
  }

  private static CatalogProvider provider(UUID course) {
    return new CatalogProvider(UUID.randomUUID(), ORG, course, "api-groq-com", "Groq", "https://api.groq.com/openai/v1",
        "groq", ACTOR, Instant.parse("2026-11-21T12:00:00Z"));
  }

  private static ByokModel model(UUID deployment) {
    return new ByokModel(deployment, "api-groq-com", "m", "m", false, true,
        new Origin("openai-compatible", "https://api.groq.com/openai/v1", "Groq"),
        Policy.defaults(RetentionClass.UNKNOWN));
  }
}
