package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.NewModel;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.ProviderDraft;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/** Gemini y Anthropic son proveedores nativos del catálogo BYOK y un modelo se carga una sola vez. */
@Transactional
class ByokNativeCatalogIT extends AbstractIntegrationIT {
  private static final UUID ACTOR = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final String GROQ = "api-groq-com";

  @Autowired private ByokProviderService service;

  @BeforeEach
  void seed() {
    ownCourse(COURSE);
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    jdbc.update("update llm.student_key_settings set teachers_can_add = true where organization_id = ?",
        TestOrganization.ID);
  }

  private String adapterOf(UUID deployment) {
    return jdbc.queryForObject("select provider_key from llm.model_deployments where id = ?", String.class,
        deployment);
  }

  private void nativeIsCreatedWithItsAdapter(String known, String baseUrl, UUID course) {
    var provider = service.createProvider(TestOrganization.ID, course, new ProviderDraft(known, null, null), ACTOR);
    assertThat(provider.provider()).isEqualTo(known);
    assertThat(provider.baseUrl()).isEqualTo(baseUrl);
    assertThat(provider.knownId()).isEqualTo(known);
    var model = service.addModel(TestOrganization.ID, course, new NewModel(known, "m-1", true), ACTOR);
    assertThat(adapterOf(model.deploymentId())).isEqualTo(known);
    assertThat(model.provider()).isEqualTo(known);
  }

  @Test
  void geminiAndAnthropicCanBeLoadedInTheOrganizationWithTheirNativeAdapter() {
    nativeIsCreatedWithItsAdapter("gemini", "https://generativelanguage.googleapis.com", null);
    nativeIsCreatedWithItsAdapter("anthropic", "https://api.anthropic.com", null);
  }

  @Test
  void geminiAndAnthropicCanBeLoadedInACourseWithTheirNativeAdapter() {
    nativeIsCreatedWithItsAdapter("gemini", "https://generativelanguage.googleapis.com", COURSE);
    nativeIsCreatedWithItsAdapter("anthropic", "https://api.anthropic.com", COURSE);
  }

  @Test
  void aFreeUrlCannotProduceAReservedProviderId() {
    for (String url : new String[] {"https://generativelanguage.googleapis.com", "https://api.anthropic.com"}) {
      assertThatThrownBy(() -> service.createProvider(TestOrganization.ID, null,
          new ProviderDraft(null, "Mío", url), ACTOR)).isInstanceOf(CodedException.class)
          .extracting(error -> ((CodedException) error).httpStatus()).isEqualTo(422);
    }
  }

  private void expectConflict(UUID course, String provider, String model, String where) {
    assertThatThrownBy(() -> service.addModel(TestOrganization.ID, course, new NewModel(provider, model, true),
        ACTOR)).isInstanceOfSatisfying(CodedException.class, error -> {
          assertThat(error.httpStatus()).isEqualTo(409);
          assertThat(error.getMessage()).contains(where);
        });
  }

  @Test
  void aRepeatedModelIsRejectedInTheOrganizationAndInTheCourse() {
    service.createProvider(TestOrganization.ID, null, new ProviderDraft("groq", null, null), ACTOR);
    service.addModel(TestOrganization.ID, null, new NewModel(GROQ, "llama-3", true), ACTOR);
    expectConflict(null, GROQ, "llama-3", "organización");

    service.createProvider(TestOrganization.ID, null, new ProviderDraft("gemini", null, null), ACTOR);
    service.addModel(TestOrganization.ID, COURSE, new NewModel("gemini", "g-1", true), ACTOR);
    expectConflict(COURSE, "gemini", "g-1", "curso");
  }

  @Test
  void aCourseCannotRepeatAModelThatTheOrganizationAlreadyHasInThatProvider() {
    service.createProvider(TestOrganization.ID, null, new ProviderDraft("groq", null, null), ACTOR);
    service.addModel(TestOrganization.ID, null, new NewModel(GROQ, "llama-3", true), ACTOR);

    expectConflict(COURSE, GROQ, "llama-3", "organización");
    assertThat(service.addModel(TestOrganization.ID, COURSE, new NewModel(GROQ, "llama-4", true), ACTOR)
        .modelId()).isEqualTo("llama-4");
  }
}
