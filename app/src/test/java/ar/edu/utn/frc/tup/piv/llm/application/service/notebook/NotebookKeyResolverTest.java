package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelProviderLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookKeyPreferencePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookStudentKeySwitch;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookKeySource;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** El cuaderno responde con la key del alumno solo si el curso lo permite, la
 * key es del proveedor del modelo que el curso ya usa (nunca amplía los modelos)
 * y el alumno no eligió la del curso. Si eligió la suya y falla, no cae al curso. */
class NotebookKeyResolverTest {
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final UUID CREDENTIAL = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req-1", null);

  private final NotebookStudentKeySwitch keySwitch = mock(NotebookStudentKeySwitch.class);
  private final FunctionModelAssignmentPort assignments = mock(FunctionModelAssignmentPort.class);
  private final ModelProviderLookupPort providers = mock(ModelProviderLookupPort.class);
  private final StudentAssistantKeyPort keys = mock(StudentAssistantKeyPort.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final NotebookKeyPreferencePort preferences = mock(NotebookKeyPreferencePort.class);
  private NotebookKeyResolver resolver;

  @BeforeEach
  void setUp() {
    resolver = new NotebookKeyResolver(keySwitch, assignments, providers, keys, organizations, preferences);
    when(preferences.find(ORG, COURSE, STUDENT)).thenReturn(Optional.empty());
    when(organizations.requireOrganizationId()).thenReturn(ORG);
    when(keySwitch.allows(COURSE)).thenReturn(true);
    when(assignments.findConfiguration(ModelFunction.AGENT, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfiguration(DEPLOYMENT, true)));
    when(providers.providerOf(DEPLOYMENT)).thenReturn(Optional.of("openai"));
  }

  private static StoredKey key(String provider, String status) {
    return failed(provider, status, null);
  }

  private static StoredKey failed(String provider, String status, String lastFailure) {
    return new StoredKey(UUID.randomUUID(), ORG, STUDENT, provider, CREDENTIAL, status, lastFailure, null, "v1",
        null, null, null, null, "sk-...1234", 0, 0, 1, null);
  }

  @Test
  void anActiveKeyOfTheCourseProviderAnswersWithTheCourseModel() {
    when(keys.list(ORG, STUDENT)).thenReturn(List.of(key("gemini", StudentAssistantKeyPort.ACTIVE),
        key("openai", StudentAssistantKeyPort.ACTIVE)));

    var choice = resolver.resolve(COURSE, ACTOR);

    assertThat(choice.source()).isEqualTo("student");
    assertThat(choice.reason()).isNull();
    assertThat(choice.use().provider()).isEqualTo("openai");
    assertThat(choice.use().call().deploymentId()).isEqualTo(DEPLOYMENT);
    assertThat(choice.use().call().credentialId()).isEqualTo(CREDENTIAL);
    assertThat(choice.courseProviders()).containsExactly("openai");
    assertThat(choice.choice()).isEqualTo(NotebookKeySource.STUDENT);
    assertThat(choice.applicable()).isTrue();
    assertThat(choice.blocked()).isFalse();
  }

  @Test
  void withTheSwitchOffItIsTheCourseKeyAndStillTellsWhetherTheStudentHasAKey() {
    when(keySwitch.allows(COURSE)).thenReturn(false);
    when(keys.list(ORG, STUDENT)).thenReturn(List.of(key("openai", StudentAssistantKeyPort.ACTIVE)));

    var choice = resolver.resolve(COURSE, ACTOR);

    assertThat(choice.source()).isEqualTo("course");
    assertThat(choice.reason()).isEqualTo(NotebookKeyChoice.SWITCH_OFF);
    assertThat(choice.hasKey()).isTrue();
    assertThat(choice.applicable()).isFalse();
    verify(preferences, never()).find(any(), any(), any());

    when(keys.list(ORG, STUDENT)).thenReturn(List.of());
    assertThat(resolver.resolve(COURSE, ACTOR).hasKey()).isFalse();
  }

  @Test
  void withoutAnyKeyItIsTheCourseKeyWithoutReadingThePreference() {
    when(keys.list(ORG, STUDENT)).thenReturn(List.of());

    var choice = resolver.resolve(COURSE, ACTOR);

    assertThat(choice.reason()).isEqualTo(NotebookKeyChoice.NO_KEY);
    assertThat(choice.hasKey()).isFalse();
    assertThat(choice.choice()).isEqualTo(NotebookKeySource.COURSE);
    verify(preferences, never()).find(any(), any(), any());
  }

  @Test
  void aFailingKeyThatTheStudentChoseNeverFallsBackToTheCourseKey() {
    when(keys.list(ORG, STUDENT)).thenReturn(List.of(failed("openai", StudentAssistantKeyPort.FAILING,
        "STUDENT_KEY_INVALID")));

    var choice = resolver.resolve(COURSE, ACTOR);

    assertThat(choice.use()).isNull();
    assertThat(choice.reason()).isEqualTo(NotebookKeyChoice.KEY_FAILING);
    assertThat(choice.blocked()).isTrue();
    assertThat(choice.ownLane()).isTrue();
    assertThat(choice.applicable()).isFalse();
    assertThat(choice.failure()).isEqualTo("invalid_key");
    assertThat(choice.hasKey()).isTrue();
  }

  @Test
  void aSuspendedKeyWithoutQuotaIsReportedAsQuotaExhausted() {
    when(keys.list(ORG, STUDENT)).thenReturn(List.of(failed("openai", StudentAssistantKeyPort.SUSPENDED,
        "STUDENT_KEY_QUOTA")));
    when(preferences.find(ORG, COURSE, STUDENT)).thenReturn(Optional.of(NotebookKeySource.STUDENT));

    var choice = resolver.resolve(COURSE, ACTOR);

    assertThat(choice.reason()).isEqualTo(NotebookKeyChoice.KEY_FAILING);
    assertThat(choice.failure()).isEqualTo("quota_exhausted");
  }

  @Test
  void choosingTheCourseKeyAnswersWithItEvenWithAnActiveKey() {
    when(keys.list(ORG, STUDENT)).thenReturn(List.of(key("openai", StudentAssistantKeyPort.ACTIVE)));
    when(preferences.find(ORG, COURSE, STUDENT)).thenReturn(Optional.of(NotebookKeySource.COURSE));

    var choice = resolver.resolve(COURSE, ACTOR);

    assertThat(choice.source()).isEqualTo("course");
    assertThat(choice.reason()).isEqualTo(NotebookKeyChoice.CHOSEN_COURSE);
    assertThat(choice.choice()).isEqualTo(NotebookKeySource.COURSE);
    assertThat(choice.applicable()).isTrue();
    assertThat(choice.ownLane()).isFalse();
  }

  @Test
  void choosingTheCourseKeyWithAFailingKeyAnswersWithTheCourseAndIsNotApplicable() {
    when(keys.list(ORG, STUDENT)).thenReturn(List.of(failed("openai", StudentAssistantKeyPort.FAILING, null)));
    when(preferences.find(ORG, COURSE, STUDENT)).thenReturn(Optional.of(NotebookKeySource.COURSE));

    var choice = resolver.resolve(COURSE, ACTOR);

    assertThat(choice.reason()).isEqualTo(NotebookKeyChoice.CHOSEN_COURSE);
    assertThat(choice.blocked()).isFalse();
    assertThat(choice.applicable()).isFalse();
  }

  @Test
  void aWantedSourceIsEvaluatedInsteadOfTheStoredOne() {
    when(keys.list(ORG, STUDENT)).thenReturn(List.of(key("openai", StudentAssistantKeyPort.ACTIVE)));
    when(preferences.find(ORG, COURSE, STUDENT)).thenReturn(Optional.of(NotebookKeySource.COURSE));

    var choice = resolver.resolve(COURSE, ACTOR, NotebookKeySource.STUDENT);

    assertThat(choice.source()).isEqualTo("student");
    verify(preferences, never()).find(any(), any(), any());
  }

  @Test
  void aKeyOfAnotherProviderDoesNotWidenTheCourseModels() {
    when(keys.list(ORG, STUDENT)).thenReturn(List.of(key("anthropic", StudentAssistantKeyPort.ACTIVE)));

    var choice = resolver.resolve(COURSE, ACTOR);

    assertThat(choice.use()).isNull();
    assertThat(choice.reason()).isEqualTo(NotebookKeyChoice.PROVIDER_MISMATCH);
    assertThat(choice.hasKey()).isTrue();
    assertThat(choice.courseProviders()).containsExactly("openai");
  }

  @Test
  void aCourseWithoutAnEnabledModelNeverUsesTheStudentKey() {
    when(keys.list(ORG, STUDENT)).thenReturn(List.of(key("openai", StudentAssistantKeyPort.ACTIVE)));
    when(assignments.findConfiguration(ModelFunction.AGENT, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfiguration(DEPLOYMENT, false)));

    var choice = resolver.resolve(COURSE, ACTOR);

    assertThat(choice.use()).isNull();
    assertThat(choice.reason()).isEqualTo(NotebookKeyChoice.NO_COURSE_MODEL);
    assertThat(choice.applicable()).isFalse();
  }

  @Test
  void aFailingKeyOfAnotherProviderStillAnswersWithTheCourseKey() {
    when(keys.list(ORG, STUDENT)).thenReturn(List.of(key("anthropic", StudentAssistantKeyPort.FAILING)));

    var choice = resolver.resolve(COURSE, ACTOR);

    assertThat(choice.reason()).isEqualTo(NotebookKeyChoice.PROVIDER_MISMATCH);
    assertThat(choice.blocked()).isFalse();
    assertThat(choice.choice()).isEqualTo(NotebookKeySource.STUDENT);
  }
}
