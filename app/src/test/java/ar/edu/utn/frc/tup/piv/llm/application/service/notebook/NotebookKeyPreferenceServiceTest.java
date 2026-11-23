package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookKeyPreferencePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.StudentCall;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentKeyUse;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookKeySource;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** La key del curso se elige siempre; la propia, solo si hoy podría responder. */
class NotebookKeyPreferenceServiceTest {
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req-1", null);
  private static final StudentKeyUse USE = new StudentKeyUse(new StudentCall(UUID.randomUUID(), UUID.randomUUID()),
      "openai");

  private final NotebookKeyResolver resolver = mock(NotebookKeyResolver.class);
  private final NotebookKeyPreferencePort preferences = mock(NotebookKeyPreferencePort.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final NotebookKeyPreferenceService service =
      new NotebookKeyPreferenceService(resolver, preferences, organizations);

  @BeforeEach
  void setUp() {
    when(organizations.requireOrganizationId()).thenReturn(ORG);
  }

  @Test
  void theCourseKeyIsAlwaysAcceptedAndSaved() {
    var chosen = new NotebookKeyChoice(null, NotebookKeyChoice.CHOSEN_COURSE, List.of("openai"), true,
        NotebookKeySource.COURSE, null);
    when(resolver.resolve(COURSE, ACTOR, NotebookKeySource.COURSE)).thenReturn(chosen);

    assertThat(service.choose(COURSE, ACTOR, NotebookKeySource.COURSE)).isSameAs(chosen);
    verify(preferences).save(ORG, COURSE, STUDENT, NotebookKeySource.COURSE);
  }

  @Test
  void theCourseKeyIsAcceptedEvenWithTheSwitchOff() {
    when(resolver.resolve(COURSE, ACTOR, NotebookKeySource.COURSE))
        .thenReturn(NotebookKeyChoice.course(NotebookKeyChoice.SWITCH_OFF, List.of(), false));

    service.choose(COURSE, ACTOR, NotebookKeySource.COURSE);

    verify(preferences).save(ORG, COURSE, STUDENT, NotebookKeySource.COURSE);
  }

  @Test
  void anUsableOwnKeyIsAcceptedAndSaved() {
    when(resolver.resolve(COURSE, ACTOR, NotebookKeySource.STUDENT))
        .thenReturn(NotebookKeyChoice.student(USE, List.of("openai")));

    var choice = service.choose(COURSE, ACTOR, NotebookKeySource.STUDENT);

    assertThat(choice.source()).isEqualTo("student");
    verify(preferences).save(ORG, COURSE, STUDENT, NotebookKeySource.STUDENT);
  }

  @ParameterizedTest
  @ValueSource(strings = {NotebookKeyChoice.SWITCH_OFF, NotebookKeyChoice.NO_KEY, NotebookKeyChoice.NO_COURSE_MODEL,
      NotebookKeyChoice.PROVIDER_MISMATCH, NotebookKeyChoice.KEY_FAILING})
  void anOwnKeyThatCannotAnswerIs422WithTheReasonAndIsNotSaved(String reason) {
    when(resolver.resolve(COURSE, ACTOR, NotebookKeySource.STUDENT)).thenReturn(new NotebookKeyChoice(null, reason,
        List.of("openai"), true, NotebookKeySource.STUDENT, null));

    assertThatThrownBy(() -> service.choose(COURSE, ACTOR, NotebookKeySource.STUDENT))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo(CatalogCodes.VALIDATION_ERROR);
          assertThat(e.httpStatus()).isEqualTo(422);
          assertThat(e.errors().getFirst()).containsEntry("field", "source")
              .containsEntry("params", java.util.Map.of("reason", reason));
          assertThat(e.getMessage()).isNotBlank();
        });
    verify(preferences, never()).save(any(), any(), any(), any());
  }
}
