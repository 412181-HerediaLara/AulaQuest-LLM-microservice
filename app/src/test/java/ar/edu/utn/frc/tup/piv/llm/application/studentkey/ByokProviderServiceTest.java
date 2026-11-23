package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.Origin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort.CatalogProvider;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort.NewProvider;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.ProviderDraft;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalogProperties.KnownProvider;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ByokProviderServiceTest {
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID OTHER_COURSE = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-21T12:00:00Z");
  private static final String GROQ_URL = "https://api.groq.com/openai/v1";
  private static final String GROQ_ID = "api-groq-com";

  private final ByokProviderPort providers = mock(ByokProviderPort.class);
  private final ByokModelPort models = mock(ByokModelPort.class);
  private final StudentKeySettingsService settings = mock(StudentKeySettingsService.class);
  private ByokProviderService service;

  @BeforeEach
  void wire() {
    var known = new StudentKeyCatalogProperties();
    known.setKnownProviders(List.of(new KnownProvider("groq", "Groq", GROQ_URL)));
    service = new ByokProviderService(providers, models, settings, known, Clock.fixed(NOW, ZoneOffset.UTC), false);
    when(providers.create(eq(ORG), any(), eq(ACTOR), eq(NOW))).thenAnswer(call -> {
      NewProvider fresh = call.getArgument(1);
      return provider(fresh.courseCohortId(), fresh.provider(), fresh.baseUrl());
    });
  }

  private static CatalogProvider provider(UUID course, String id, String url) {
    return new CatalogProvider(UUID.randomUUID(), ORG, course, id, "Label", url, null, ACTOR, NOW);
  }

  private static ProviderDraft other(String label, String url) {
    return new ProviderDraft(null, label, url);
  }

  private static void assertStatus(Throwable failure, int status, String code) {
    assertThat(failure).isInstanceOf(CodedException.class);
    assertThat(((CodedException) failure).httpStatus()).isEqualTo(status);
    assertThat(((CodedException) failure).code()).isEqualTo(code);
  }

  @Test
  void aKnownProviderIsCreatedWithItsListUrlAndTheIdOfItsHost() {
    var created = service.createProvider(ORG, null, new ProviderDraft("groq", null, null), ACTOR);

    assertThat(created.provider()).isEqualTo(GROQ_ID);
    verify(providers).create(ORG, new NewProvider(null, GROQ_ID, "Groq", GROQ_URL, "groq"), ACTOR, NOW);
  }

  @Test
  void anOtherProviderKeepsItsLabelAndDropsTheTrailingSlash() {
    service.createProvider(ORG, null, other(" Mi proveedor ", " https://llm.example.org/v1/ "), ACTOR);

    verify(providers).create(ORG, new NewProvider(null, "llm-example-org", "Mi proveedor",
        "https://llm.example.org/v1", null), ACTOR, NOW);
  }

  @Test
  void aBadDraftIsRejectedWith422() {
    var tooLong = "x".repeat(81);
    for (ProviderDraft draft : List.of(new ProviderDraft(null, null, null),
        new ProviderDraft("groq", "Mi", "https://llm.example.org/v1"), new ProviderDraft("nope", null, null),
        other("", "https://llm.example.org/v1"), other(tooLong, "https://llm.example.org/v1"),
        other("Mi", "http://llm.example.org/v1"), other("Mi", "https://llm.example.org/v1?x=1"),
        other("Mi", "https://user:pw@llm.example.org/v1"), other("Mi", "https://10.0.0.5/v1"),
        other("Mi", "https://chatgpt.com/backend-api"), other("Mi", "https://api.anthropic.com/v1"),
        other("Mi", "https://generativelanguage.googleapis.com/v1"), other("Mi", "no es una url"))) {
      assertThatThrownBy(() -> service.createProvider(ORG, null, draft, ACTOR)).as(String.valueOf(draft))
          .isInstanceOf(CodedException.class).extracting(failure -> ((CodedException) failure).httpStatus())
          .isEqualTo(422);
    }
    verify(providers, never()).create(any(), any(), any(), any());
  }

  @Test
  void theSameHostWithAnotherUrlIs409InAnyScopeOfTheOrganization() {
    var otherUrl = "https://llm.example.org/other";
    when(providers.listAllActive(ORG)).thenReturn(List.of(provider(null, "llm-example-org", otherUrl)));
    assertThatThrownBy(() -> service.createProvider(ORG, null, other("Mi", "https://llm.example.org/v1"), ACTOR))
        .satisfies(failure -> assertStatus(failure, 409, "CONFLICT"));

    when(settings.teachersCanAdd(ORG)).thenReturn(true);
    // Un curso ajeno (A) ya fijó otra URL: el curso B también recibe 409.
    when(providers.listAllActive(ORG)).thenReturn(List.of(provider(OTHER_COURSE, "llm-example-org", otherUrl)));
    assertThatThrownBy(() -> service.createProvider(ORG, COURSE, other("Mi", "https://llm.example.org/v1"), ACTOR))
        .satisfies(failure -> assertStatus(failure, 409, "CONFLICT"));
    // Y el ADMIN, después del curso A.
    assertThatThrownBy(() -> service.createProvider(ORG, null, other("Mi", "https://llm.example.org/v1"), ACTOR))
        .satisfies(failure -> assertStatus(failure, 409, "CONFLICT"));
    verify(providers, never()).create(any(), any(), any(), any());
  }

  @Test
  void modelsOfOrganizationCredentialsNoLongerReserveTheProviderUrl() {
    // ADR-037 D1: los modelos de credenciales ya no son BYOK, así que el alta no los consulta.
    service.createProvider(ORG, null, new ProviderDraft("groq", null, null), ACTOR);

    verify(models, never()).list(any());
    verify(providers).create(ORG, new NewProvider(null, GROQ_ID, "Groq", GROQ_URL, "groq"), ACTOR, NOW);
  }

  @Test
  void theSameUrlOfAnotherCourseIsNotReusedButCreatedInItsOwnScope() {
    when(settings.teachersCanAdd(ORG)).thenReturn(true);
    when(providers.listAllActive(ORG)).thenReturn(List.of(provider(OTHER_COURSE, GROQ_ID, GROQ_URL)));

    service.createProvider(ORG, COURSE, new ProviderDraft("groq", null, null), ACTOR);

    verify(providers).create(ORG, new NewProvider(COURSE, GROQ_ID, "Groq", GROQ_URL, "groq"), ACTOR, NOW);
  }

  @Test
  void theOrganizationProviderWinsOverTheCourseOneWithTheSameUrlWhateverTheListOrder() {
    var ofCourse = new CatalogProvider(UUID.randomUUID(), ORG, COURSE, GROQ_ID, "A", GROQ_URL, null, ACTOR, NOW);
    var ofOrganization = new CatalogProvider(UUID.randomUUID(), ORG, null, GROQ_ID, "Z", GROQ_URL, null, ACTOR, NOW);
    when(settings.teachersCanAdd(ORG)).thenReturn(true);
    when(providers.listAllActive(ORG)).thenReturn(List.of(ofCourse, ofOrganization));

    assertThat(service.createProvider(ORG, COURSE, new ProviderDraft("groq", null, null), ACTOR))
        .isSameAs(ofOrganization);
    verify(providers, never()).create(any(), any(), any(), any());
  }

  @Test
  void everyCatalogWriteTakesTheOrganizationLockBeforeChecking() {
    service.createProvider(ORG, null, new ProviderDraft("groq", null, null), ACTOR);
    var target = provider(null, GROQ_ID, GROQ_URL);
    when(providers.findActive(ORG, null, GROQ_ID)).thenReturn(Optional.of(target));
    when(models.addProviderModel(ORG, target.id(), null, "llama")).thenReturn(new ByokModel(UUID.randomUUID(),
        GROQ_ID, "llama", "llama", false, false, new Origin("openai-compatible", GROQ_URL, "Groq"),
        Policy.defaults(RetentionClass.UNKNOWN)));
    service.addModel(ORG, null, new ByokProviderService.NewModel(GROQ_ID, "llama", true), ACTOR);

    var order = org.mockito.Mockito.inOrder(providers, models);
    order.verify(providers).lockOrganization(ORG);
    order.verify(providers).create(any(), any(), any(), any());
    order.verify(providers).lockOrganization(ORG);
    order.verify(models).providerModelExists(any(), any(), any(), any());
  }

  @Test
  void theSameUrlReusesTheExistingProviderWithoutDuplicatingIt() {
    var existing = provider(null, GROQ_ID, GROQ_URL);
    when(providers.listAllActive(ORG)).thenReturn(List.of(existing));
    when(settings.teachersCanAdd(ORG)).thenReturn(true);

    assertThat(service.createProvider(ORG, COURSE, new ProviderDraft("groq", null, null), ACTOR)).isSameAs(existing);
    assertThat(service.createProvider(ORG, null, new ProviderDraft("groq", null, null), ACTOR)).isSameAs(existing);
    verify(providers, never()).create(any(), any(), any(), any());
  }

  @Test
  void theLimitsAre50ProvidersPerOrganizationAnd10PerCourse() {
    when(providers.countOrganization(ORG)).thenReturn(50);
    assertThatThrownBy(() -> service.createProvider(ORG, null, new ProviderDraft("groq", null, null), ACTOR))
        .satisfies(failure -> assertThat(((CodedException) failure).httpStatus()).isEqualTo(422));
    when(settings.teachersCanAdd(ORG)).thenReturn(true);
    when(providers.countCourse(ORG, COURSE)).thenReturn(10);
    assertThatThrownBy(() -> service.createProvider(ORG, COURSE, new ProviderDraft("groq", null, null), ACTOR))
        .satisfies(failure -> assertThat(((CodedException) failure).errors().toString()).contains("max=10"));
  }

  @Test
  void aTeacherCannotAddWhileTheOrganizationHasItOff() {
    assertThatThrownBy(() -> service.createProvider(ORG, COURSE, new ProviderDraft("groq", null, null), ACTOR))
        .satisfies(failure -> assertStatus(failure, 403, "BYOK_CATALOG_TEACHERS_OFF"));
    assertThatThrownBy(() -> service.addModel(ORG, COURSE, new ByokProviderService.NewModel(GROQ_ID, "llama", true), ACTOR))
        .satisfies(failure -> assertStatus(failure, 403, "BYOK_CATALOG_TEACHERS_OFF"));
  }

  @Test
  void aModelOfAHostWithoutNoStoreNeedsTheRetentionAcceptedAndIsMarkedAndAcceptedInTheSameStep() {
    var target = provider(null, GROQ_ID, GROQ_URL);
    when(providers.findActive(ORG, null, GROQ_ID)).thenReturn(Optional.of(target));
    assertThatThrownBy(() -> service.addModel(ORG, null, new ByokProviderService.NewModel(GROQ_ID, "llama", false), ACTOR))
        .satisfies(failure -> assertThat(((CodedException) failure).httpStatus()).isEqualTo(422));
    var created = new ByokModel(UUID.randomUUID(), GROQ_ID, "llama", "llama", false, false,
        new Origin("openai-compatible", GROQ_URL, "Groq"), Policy.defaults(RetentionClass.UNKNOWN));
    when(models.addProviderModel(ORG, target.id(), null, "llama")).thenReturn(created);

    var added = service.addModel(ORG, null, new ByokProviderService.NewModel(GROQ_ID, " llama ", true), ACTOR);

    verify(models).markCatalogModel(ORG, created.deploymentId(), RetentionClass.UNKNOWN, true, ACTOR, NOW);
    assertThat(added.codeAgentEnabled()).isTrue();
    assertThat(added.policy().acceptedForAssistedLevels()).isTrue();
    assertThat(added.policy().acceptedBy()).isEqualTo(ACTOR);
  }

  @Test
  void aModelOfOfficialOpenAiNeedsNoAcceptance() {
    var openai = provider(null, "openai", "https://api.openai.com/v1");
    when(providers.findActive(ORG, null, "openai")).thenReturn(Optional.of(openai));
    var created = new ByokModel(UUID.randomUUID(), "openai", "gpt", "gpt", false, false,
        new Origin("openai-compatible", openai.baseUrl(), "OpenAI"), Policy.defaults(RetentionClass.FORCED_NO_STORE));
    when(models.addProviderModel(ORG, openai.id(), null, "gpt")).thenReturn(created);

    var added = service.addModel(ORG, null, new ByokProviderService.NewModel("openai", "gpt", false), ACTOR);

    verify(models).markCatalogModel(ORG, created.deploymentId(), RetentionClass.FORCED_NO_STORE, false, ACTOR, NOW);
    assertThat(added.policy().acceptedForAssistedLevels()).isFalse();
  }

  @Test
  void aModelNeedsACatalogProviderOfTheScopeAndAValidIdAndRoomAndNoDuplicate() {
    assertThatThrownBy(() -> service.addModel(ORG, null, new ByokProviderService.NewModel("chatgpt-codex", "x", true), ACTOR))
        .satisfies(failure -> assertThat(((CodedException) failure).httpStatus()).isEqualTo(422));
    when(settings.teachersCanAdd(ORG)).thenReturn(true);
    when(providers.findActive(ORG, null, GROQ_ID)).thenReturn(Optional.empty());
    when(providers.findActive(ORG, COURSE, GROQ_ID)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.addModel(ORG, COURSE, new ByokProviderService.NewModel(GROQ_ID, "x", true), ACTOR))
        .satisfies(failure -> assertThat(((CodedException) failure).httpStatus()).isEqualTo(422));

    var target = provider(COURSE, GROQ_ID, GROQ_URL);
    when(providers.findActive(ORG, COURSE, GROQ_ID)).thenReturn(Optional.of(target));
    assertThatThrownBy(() -> service.addModel(ORG, COURSE, new ByokProviderService.NewModel(GROQ_ID, "no valido!", true), ACTOR))
        .satisfies(failure -> assertThat(((CodedException) failure).httpStatus()).isEqualTo(422));
    when(models.providerModelExists(ORG, target.provider(), COURSE, "llama")).thenReturn(true);
    assertThatThrownBy(() -> service.addModel(ORG, COURSE, new ByokProviderService.NewModel(GROQ_ID, "llama", true), ACTOR))
        .satisfies(failure -> assertStatus(failure, 409, "CONFLICT"));
    when(models.providerModelExists(ORG, target.provider(), COURSE, "llama")).thenReturn(false);
    when(models.countCatalogModels(ORG, COURSE)).thenReturn(50);
    assertThatThrownBy(() -> service.addModel(ORG, COURSE, new ByokProviderService.NewModel(GROQ_ID, "llama", true), ACTOR))
        .satisfies(failure -> assertThat(((CodedException) failure).errors().toString()).contains("max=50"));
    when(models.countCatalogModels(ORG, null)).thenReturn(200);
    when(providers.findActive(ORG, null, "other")).thenReturn(Optional.of(provider(null, "other", GROQ_URL)));
    assertThatThrownBy(() -> service.addModel(ORG, null, new ByokProviderService.NewModel("other", "llama", true), ACTOR))
        .satisfies(failure -> assertThat(((CodedException) failure).errors().toString()).contains("max=200"));
    verify(models, never()).addProviderModel(any(), any(), any(), any());
  }

  @Test
  void providerRemovalLocksBeforeRemovingModels() {
    var target = provider(null, GROQ_ID, GROQ_URL);
    when(providers.find(ORG, target.id())).thenReturn(Optional.of(target));

    service.removeProvider(ORG, null, target.id());

    var order = org.mockito.Mockito.inOrder(providers, models);
    order.verify(providers).lockOrganization(ORG);
    order.verify(models).removeProviderModels(ORG, target.id());
  }
  @Test
  void aTeacherAddsModelsToAnOrganizationProvider() {
    when(settings.teachersCanAdd(ORG)).thenReturn(true);
    var target = provider(null, GROQ_ID, GROQ_URL);
    when(providers.findActive(ORG, null, GROQ_ID)).thenReturn(Optional.of(target));
    var created = new ByokModel(UUID.randomUUID(), GROQ_ID, "llama", "llama", false, false,
        new Origin("openai-compatible", GROQ_URL, "Groq"), Policy.defaults(RetentionClass.UNKNOWN));
    when(models.addProviderModel(ORG, target.id(), COURSE, "llama")).thenReturn(created);

    assertThat(service.addModel(ORG, COURSE, new ByokProviderService.NewModel(GROQ_ID, "llama", true), ACTOR).deploymentId())
        .isEqualTo(created.deploymentId());
  }

  @Test
  void removingAProviderTakesItsModelsAndOnlyAcceptsTheRightScope() {
    var ofOrganization = provider(null, GROQ_ID, GROQ_URL);
    var ofCourse = provider(COURSE, "llm-example-org", "https://llm.example.org/v1");
    when(providers.find(ORG, ofOrganization.id())).thenReturn(Optional.of(ofOrganization));
    when(providers.find(ORG, ofCourse.id())).thenReturn(Optional.of(ofCourse));

    assertThatThrownBy(() -> service.removeProvider(ORG, COURSE, ofOrganization.id()))
        .isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.removeProvider(ORG, null, ofCourse.id()))
        .isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.removeProvider(ORG, null, UUID.randomUUID()))
        .isInstanceOf(ResourceNotFoundException.class);
    service.removeProvider(ORG, null, ofOrganization.id());
    service.removeProvider(ORG, COURSE, ofCourse.id());

    verify(providers, org.mockito.Mockito.times(5)).lockOrganization(ORG);
    verify(models).removeProviderModels(ORG, ofOrganization.id());
    verify(providers).remove(ORG, ofOrganization.id(), NOW);
    verify(models).removeProviderModels(ORG, ofCourse.id());
    verify(providers).remove(ORG, ofCourse.id(), NOW);
  }

  @Test
  void aTeacherRemovesOnlyModelsOfTheCourseEvenWithTheSwitchOff() {
    var own = new ByokModel(UUID.randomUUID(), GROQ_ID, "llama", "llama", false, true,
        new Origin("openai-compatible", GROQ_URL, "Groq"), Policy.defaults(RetentionClass.UNKNOWN));
    when(models.listCourse(ORG, COURSE)).thenReturn(List.of(own));
    when(models.removeCatalogModel(ORG, own.deploymentId())).thenReturn(true);

    service.removeModel(ORG, COURSE, own.deploymentId());

    verify(models).removeCatalogModel(ORG, own.deploymentId());
    assertThatThrownBy(() -> service.removeModel(ORG, COURSE, UUID.randomUUID()))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void theAdminRemovesOrganizationModelsAndAnUnknownOneIs404() {
    var id = UUID.randomUUID();
    assertThatThrownBy(() -> service.removeModel(ORG, null, id)).isInstanceOf(ResourceNotFoundException.class);
    var model = new ByokModel(id, GROQ_ID, "llama", "llama", false, true,
        new Origin("openai-compatible", GROQ_URL, "Groq"), Policy.defaults(RetentionClass.UNKNOWN));
    when(models.catalogModel(ORG, id)).thenReturn(Optional.of(model));
    when(models.removeCatalogModel(ORG, id)).thenReturn(true);

    service.removeModel(ORG, null, id);

    verify(models).removeCatalogModel(ORG, id);
  }

  @Test
  void theOrganizationListCarriesTheModelCountsAndTheKnownListComesFromConfiguration() {
    var existing = provider(null, GROQ_ID, GROQ_URL);
    when(providers.listOrganization(ORG)).thenReturn(List.of(existing));
    when(providers.modelCounts(ORG)).thenReturn(Map.of(existing.id(), 3));
    when(providers.listForCourse(ORG, COURSE)).thenReturn(List.of(existing));

    assertThat(service.listOrganization(ORG)).singleElement().satisfies(entry -> {
      assertThat(entry.provider()).isSameAs(existing);
      assertThat(entry.models()).isEqualTo(3);
    });
    assertThat(service.listForCourse(ORG, COURSE)).containsExactly(existing);
    assertThat(service.known()).extracting(ByokProviderService.KnownProvider::id).containsExactly("groq");
  }

  @Test
  void aNativeKnownProviderKeepsItsFixedIdAndUrlAndAFreeUrlStaysReserved() {
    var known = new StudentKeyCatalogProperties();
    known.setKnownProviders(List.of(new KnownProvider("gemini", "Google Gemini",
        "https://generativelanguage.googleapis.com")));
    var native1 = new ByokProviderService(providers, models, settings, known, Clock.fixed(NOW, ZoneOffset.UTC), false);

    var created = native1.createProvider(ORG, null, new ProviderDraft("gemini", null, null), ACTOR);

    assertThat(created.provider()).isEqualTo("gemini");
    assertThat(created.baseUrl()).isEqualTo("https://generativelanguage.googleapis.com");
    assertThatThrownBy(() -> native1.createProvider(ORG, null,
        other("Mío", "https://generativelanguage.googleapis.com"), ACTOR))
        .satisfies(failure -> assertThat(((CodedException) failure).httpStatus()).isEqualTo(422));
  }

  @Test
  void aCourseCannotRepeatAModelThatTheOrganizationHasInTheSameProvider() {
    when(settings.teachersCanAdd(ORG)).thenReturn(true);
    var target = provider(null, GROQ_ID, GROQ_URL);
    when(providers.findActive(ORG, null, GROQ_ID)).thenReturn(Optional.of(target));
    when(models.providerModelExists(ORG, target.provider(), null, "llama")).thenReturn(true);

    assertThatThrownBy(() -> service.addModel(ORG, COURSE, new ByokProviderService.NewModel(GROQ_ID, "llama", true),
        ACTOR)).satisfies(failure -> {
          assertStatus(failure, 409, "CONFLICT");
          assertThat(failure.getMessage()).contains("la organización");
          assertThat(((CodedException) failure).params()).containsEntry("scope", "ORGANIZATION");
        });
  }

  @Test
  void aRepeatedModelOfTheSameCourseSaysItIsInTheCourse() {
    when(settings.teachersCanAdd(ORG)).thenReturn(true);
    var target = provider(COURSE, GROQ_ID, GROQ_URL);
    when(providers.findActive(ORG, COURSE, GROQ_ID)).thenReturn(Optional.of(target));
    when(models.providerModelExists(ORG, GROQ_ID, COURSE, "llama")).thenReturn(true);

    assertThatThrownBy(() -> service.addModel(ORG, COURSE, new ByokProviderService.NewModel(GROQ_ID, "llama", true),
        ACTOR)).satisfies(failure -> {
          assertStatus(failure, 409, "CONFLICT");
          assertThat(((CodedException) failure).params()).containsEntry("scope", "COURSE");
        });
    verify(models, never()).courseCopies(any(), any(), any());
  }

  @Test
  void theDuplicateCheckUsesThePublicProviderIdNotTheProviderRow() {
    // El curso tiene su propia fila "groq"; el modelo de la organización está en otra fila con el mismo id.
    when(settings.teachersCanAdd(ORG)).thenReturn(true);
    var ofCourse = provider(COURSE, GROQ_ID, GROQ_URL);
    when(providers.findActive(ORG, null, GROQ_ID)).thenReturn(Optional.empty());
    when(providers.findActive(ORG, COURSE, GROQ_ID)).thenReturn(Optional.of(ofCourse));
    when(models.providerModelExists(ORG, GROQ_ID, null, "llama")).thenReturn(true);

    assertThatThrownBy(() -> service.addModel(ORG, COURSE, new ByokProviderService.NewModel(GROQ_ID, "llama", true),
        ACTOR)).satisfies(failure -> assertThat(((CodedException) failure).params())
            .containsEntry("scope", "ORGANIZATION"));
    verify(models, never()).addProviderModel(any(), any(), any(), any());
  }

  @Test
  void anOrganizationModelTakesOverTheCopiesTheCoursesAlreadyHad() {
    var target = provider(null, GROQ_ID, GROQ_URL);
    var copy = UUID.randomUUID();
    var created = new ByokModel(UUID.randomUUID(), GROQ_ID, "llama", "llama", false, false,
        new Origin("openai-compatible", GROQ_URL, "Groq"), Policy.defaults(RetentionClass.UNKNOWN));
    when(providers.findActive(ORG, null, GROQ_ID)).thenReturn(Optional.of(target));
    when(models.courseCopies(ORG, GROQ_ID, "llama")).thenReturn(List.of(copy));
    when(models.addProviderModel(ORG, target.id(), null, "llama")).thenReturn(created);

    service.addModel(ORG, null, new ByokProviderService.NewModel(GROQ_ID, "llama", true), ACTOR);

    var order = org.mockito.Mockito.inOrder(models);
    order.verify(models).addProviderModel(ORG, target.id(), null, "llama");
    order.verify(models).promoteCourseCopies(ORG, List.of(copy), created.deploymentId());
  }

  @Test
  void anOrganizationModelWithoutCourseCopiesPromotesNothing() {
    var target = provider(null, GROQ_ID, GROQ_URL);
    when(providers.findActive(ORG, null, GROQ_ID)).thenReturn(Optional.of(target));
    when(models.addProviderModel(ORG, target.id(), null, "llama")).thenReturn(new ByokModel(UUID.randomUUID(),
        GROQ_ID, "llama", "llama", false, false, new Origin("openai-compatible", GROQ_URL, "Groq"),
        Policy.defaults(RetentionClass.UNKNOWN)));

    service.addModel(ORG, null, new ByokProviderService.NewModel(GROQ_ID, "llama", true), ACTOR);

    verify(models, never()).promoteCourseCopies(any(), any(), any());
  }
}
