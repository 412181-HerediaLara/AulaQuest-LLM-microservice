package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionPin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelProviderLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookKeyPreferencePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookModelPreferencePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookStudentKeySwitch;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.ModelRetention;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.RetentionClass;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookKeySource;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Con modelos fijados por el curso para la key del alumno, el cuaderno responde
 * con la key de otro proveedor que el modelo del curso, y con el modelo que el
 * alumno eligió mientras siga usable. Sin ellos, todo sigue igual que antes. */
class NotebookKeyResolverPinnedKeysTest {
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID COURSE_MODEL = UUID.randomUUID();
  private static final UUID GROQ_PIN = UUID.randomUUID();
  private static final UUID OPENAI_PIN = UUID.randomUUID();
  private static final UUID CREDENTIAL = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req-1", null);

  private final NotebookStudentKeySwitch keySwitch = mock(NotebookStudentKeySwitch.class);
  private final FunctionModelAssignmentPort assignments = mock(FunctionModelAssignmentPort.class);
  private final ModelProviderLookupPort providers = mock(ModelProviderLookupPort.class);
  private final StudentAssistantKeyPort keys = mock(StudentAssistantKeyPort.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final NotebookKeyPreferencePort preferences = mock(NotebookKeyPreferencePort.class);
  private final CourseStudentKeyPolicyPort policies = mock(CourseStudentKeyPolicyPort.class);
  private final StudentKeyCatalog catalog = mock(StudentKeyCatalog.class);
  private final NotebookModelPreferencePort models = mock(NotebookModelPreferencePort.class);
  private NotebookKeyResolver resolver;

  @BeforeEach
  void setUp() {
    resolver = new NotebookKeyResolver(keySwitch, assignments, providers, keys, organizations, preferences);
    resolver.usePinnedKeys(new NotebookPinnedKeys(policies, catalog, keys, models, organizations));
    when(preferences.find(ORG, COURSE, STUDENT)).thenReturn(Optional.empty());
    when(models.find(ORG, COURSE, STUDENT)).thenReturn(Optional.empty());
    when(organizations.requireOrganizationId()).thenReturn(ORG);
    when(keySwitch.allows(COURSE)).thenReturn(true);
    when(assignments.findConfiguration(ModelFunction.AGENT, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfiguration(COURSE_MODEL, true)));
    when(providers.providerOf(COURSE_MODEL)).thenReturn(Optional.of("openai"));
    when(catalog.admittedIds(ORG, List.of(COURSE))).thenReturn(List.of("groq", "openai"));
    when(keys.enabledDeployments(eq(ORG), eq(CourseStudentKeyPolicyPort.CODE_AGENT), any()))
        .thenReturn(Set.of(GROQ_PIN, OPENAI_PIN));
    var accepted = new ModelRetention(RetentionClass.FORCED_NO_STORE, false);
    when(keys.retentionOf(eq(ORG), any())).thenReturn(Map.of(GROQ_PIN, accepted, OPENAI_PIN, accepted));
    when(policies.availableModels(eq(ORG), eq(COURSE), anyList())).thenReturn(List.of());
    pins(new FunctionPin("groq", CourseStudentKeyPolicyPort.CODE_AGENT, GROQ_PIN, "llama"),
        new FunctionPin("openai", CourseStudentKeyPolicyPort.CODE_AGENT, OPENAI_PIN, "gpt-mini"));
  }

  private void pins(FunctionPin... functionPins) {
    when(policies.find(ORG, COURSE)).thenReturn(Optional.of(new Policy(ORG, COURSE, "practice", "assessment",
        List.of(), UUID.randomUUID(), Instant.EPOCH, List.of(functionPins))));
  }

  private void studentHas(String provider) {
    when(keys.list(ORG, STUDENT)).thenReturn(List.of(new StoredKey(UUID.randomUUID(), ORG, STUDENT, provider,
        CREDENTIAL, StudentAssistantKeyPort.ACTIVE, null, null, "v1", null, null, null, null, "sk-...1234", 0, 0,
        1, null)));
  }

  @Test
  void withoutPinnedKeysWiredAMismatchIsLikeBefore() {
    var plain = new NotebookKeyResolver(keySwitch, assignments, providers, keys, organizations, preferences);
    studentHas("groq");

    var choice = plain.resolve(COURSE, ACTOR);

    assertThat(choice.reason()).isEqualTo(NotebookKeyChoice.PROVIDER_MISMATCH);
    assertThat(choice.use()).isNull();
  }

  @Test
  void aKeyOfTheCourseProviderWithoutPreferenceKeepsTheCourseModel() {
    studentHas("openai");

    var choice = resolver.resolve(COURSE, ACTOR);

    assertThat(choice.use().call().deploymentId()).isEqualTo(COURSE_MODEL);
  }

  @Test
  void aKeyOfAnotherProviderWithAPinAnswersWithThatPin() {
    studentHas("groq");

    var choice = resolver.resolve(COURSE, ACTOR);

    assertThat(choice.source()).isEqualTo("student");
    assertThat(choice.reason()).isNull();
    assertThat(choice.applicable()).isTrue();
    assertThat(choice.use().provider()).isEqualTo("groq");
    assertThat(choice.use().call().credentialId()).isEqualTo(CREDENTIAL);
    assertThat(choice.use().call().deploymentId()).isEqualTo(GROQ_PIN);
    assertThat(choice.courseProviders()).containsExactly("openai");
  }

  @Test
  void aKeyOfAnotherProviderWithoutAPinIsStillAMismatch() {
    pins(new FunctionPin("openai", CourseStudentKeyPolicyPort.CODE_AGENT, OPENAI_PIN, "gpt-mini"));
    studentHas("groq");

    var choice = resolver.resolve(COURSE, ACTOR);

    assertThat(choice.reason()).isEqualTo(NotebookKeyChoice.PROVIDER_MISMATCH);
    assertThat(choice.applicable()).isFalse();
  }

  @Test
  void choosingTheCourseKeyWithAPinIsChosenCourse() {
    studentHas("groq");

    var choice = resolver.resolve(COURSE, ACTOR, NotebookKeySource.COURSE);

    assertThat(choice.use()).isNull();
    assertThat(choice.reason()).isEqualTo(NotebookKeyChoice.CHOSEN_COURSE);
    assertThat(choice.applicable()).isTrue();
  }

  @Test
  void aUsableSavedModelWinsEvenOverTheCourseModel() {
    studentHas("openai");
    when(models.find(ORG, COURSE, STUDENT)).thenReturn(Optional.of(OPENAI_PIN));

    var choice = resolver.resolve(COURSE, ACTOR);

    assertThat(choice.use().call().deploymentId()).isEqualTo(OPENAI_PIN);
  }

  @Test
  void theSavedModelIsIgnoredWhenTheStudentChoseTheCourseKey() {
    studentHas("openai");
    when(models.find(ORG, COURSE, STUDENT)).thenReturn(Optional.of(OPENAI_PIN));

    var choice = resolver.resolve(COURSE, ACTOR, NotebookKeySource.COURSE);

    assertThat(choice.reason()).isEqualTo(NotebookKeyChoice.CHOSEN_COURSE);
  }

  @Test
  void aStaleSavedModelFallsBackToTheDefault() {
    studentHas("openai");
    when(models.find(ORG, COURSE, STUDENT)).thenReturn(Optional.of(GROQ_PIN));

    assertThat(resolver.resolve(COURSE, ACTOR).use().call().deploymentId()).isEqualTo(COURSE_MODEL);

    studentHas("groq");
    when(models.find(ORG, COURSE, STUDENT)).thenReturn(Optional.of(UUID.randomUUID()));
    assertThat(resolver.resolve(COURSE, ACTOR).use().call().deploymentId()).isEqualTo(GROQ_PIN);
  }

  @Test
  void switchOffAndNoKeyAreUnchanged() {
    studentHas("groq");
    when(keySwitch.allows(COURSE)).thenReturn(false);
    assertThat(resolver.resolve(COURSE, ACTOR).reason()).isEqualTo(NotebookKeyChoice.SWITCH_OFF);

    when(keySwitch.allows(COURSE)).thenReturn(true);
    when(keys.list(ORG, STUDENT)).thenReturn(List.of());
    assertThat(resolver.resolve(COURSE, ACTOR).reason()).isEqualTo(NotebookKeyChoice.NO_KEY);
  }

  @Test
  void withoutACourseModelItIsStillNoCourseModel() {
    when(assignments.findConfiguration(ModelFunction.AGENT, COURSE)).thenReturn(Optional.empty());
    when(models.find(ORG, COURSE, STUDENT)).thenReturn(Optional.of(GROQ_PIN));
    studentHas("groq");

    assertThat(resolver.resolve(COURSE, ACTOR).reason()).isEqualTo(NotebookKeyChoice.NO_COURSE_MODEL);
  }
}
