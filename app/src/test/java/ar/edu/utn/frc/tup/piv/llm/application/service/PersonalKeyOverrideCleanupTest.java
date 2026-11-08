package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyOverridePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyOverridePort.PersonalOverride;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyOverridePort.Place;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PersonalKeyOverrideCleanupTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID MODEL = UUID.randomUUID();

  private final PersonalKeyOverridePort overrides = mock(PersonalKeyOverridePort.class);
  private final CourseModelAssignmentService courses = mock(CourseModelAssignmentService.class);
  private final PersonalKeyActivationPort activations = mock(PersonalKeyActivationPort.class);
  private final PersonalKeyOverrideCleanup cleanup = new PersonalKeyOverrideCleanup(overrides, courses, activations,
      ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows());

  @Test
  void aTutorOverrideGoesBackToTheSystemAndBecomesTheTeachersTutorActivation() {
    when(overrides.find()).thenReturn(List.of(found(Place.COURSE_PRINCIPAL, "tutor", "chat")));
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any())).thenReturn(Optional.empty());

    assertThat(cleanup.clean()).isOne();

    verify(courses).reset(COURSE, ModelFunction.TUTOR);
    verify(activations).put(TEACHER, COURSE, PersonalKeyUse.TUTOR, MODEL);
  }

  @Test
  void anotherFunctionGoesBackToTheSystemAndKeepsTheKeyForTheTeachersGenerator() {
    when(overrides.find()).thenReturn(List.of(found(Place.COURSE_PRINCIPAL, "evaluator", "chat"),
        found(Place.COURSE_PRINCIPAL, "embedding", "embedding")));
    when(activations.find(COURSE, PersonalKeyUse.GENERATOR, TEACHER)).thenReturn(Optional.empty());

    assertThat(cleanup.clean()).isEqualTo(2);

    verify(courses).reset(COURSE, ModelFunction.EVALUATOR);
    verify(courses).reset(COURSE, ModelFunction.EMBEDDING);
    verify(activations).put(TEACHER, COURSE, PersonalKeyUse.GENERATOR, MODEL);
  }

  @Test
  void backupsAndPreviousEvaluatorsAreRemovedWithoutPromotingABackupToTutor() {
    when(overrides.find()).thenReturn(List.of(found(Place.COURSE_BACKUP, "tutor", "chat"),
        found(Place.COURSE_PREVIOUS, "evaluator", "chat")));
    when(overrides.deleteBackup(COURSE, "tutor", MODEL)).thenReturn(true);
    when(overrides.clearPrevious(COURSE, "evaluator")).thenReturn(true);
    when(activations.find(COURSE, PersonalKeyUse.GENERATOR, TEACHER)).thenReturn(Optional.empty());

    assertThat(cleanup.clean()).isEqualTo(2);

    verify(activations, never()).put(any(), any(), org.mockito.ArgumentMatchers.eq(PersonalKeyUse.TUTOR), any());
    verify(activations).put(TEACHER, COURSE, PersonalKeyUse.GENERATOR, MODEL);
  }

  @Test
  void itNeverOverwritesWhatTheTeacherAlreadyChoseNorTouchesGlobalAssignments() {
    var existing = mock(PersonalKeyActivationPort.Activation.class);
    when(overrides.find()).thenReturn(List.of(found(Place.COURSE_PRINCIPAL, "tutor", "chat"),
        found(Place.COURSE_PRINCIPAL, "moderator", "chat"),
        new PersonalOverride(Place.GLOBAL, null, "tutor", MODEL, TEACHER, "chat")));
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any())).thenReturn(Optional.of(existing));
    when(activations.find(COURSE, PersonalKeyUse.GENERATOR, TEACHER)).thenReturn(Optional.of(existing));

    assertThat(cleanup.clean()).isEqualTo(2);

    verify(activations, never()).put(any(), any(), any(), any());
  }

  @Test
  void aFailingAssignmentIsSkippedAndTheRestAreStillCleaned() {
    when(overrides.find()).thenReturn(List.of(found(Place.COURSE_PRINCIPAL, "evaluator", "chat"),
        found(Place.COURSE_PRINCIPAL, "tutor", "chat")));
    doThrow(new IllegalStateException("base caída")).when(courses).reset(COURSE, ModelFunction.EVALUATOR);
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any())).thenReturn(Optional.empty());

    assertThat(cleanup.clean()).isOne();

    verify(courses).reset(COURSE, ModelFunction.TUTOR);
    verify(activations).put(TEACHER, COURSE, PersonalKeyUse.TUTOR, MODEL);
  }

  @Test
  void whenTheAssignmentsCannotBeReadItDoesNotStopTheStartup() {
    when(overrides.find()).thenThrow(new IllegalStateException("base caída"));

    assertThat(cleanup.clean()).isZero();

    verify(courses, never()).reset(any(), any());
  }

  @Test
  void withNothingToCleanItDoesNothing() {
    when(overrides.find()).thenReturn(List.of());

    assertThat(cleanup.clean()).isZero();
  }

  private static PersonalOverride found(Place place, String function, String kind) {
    return new PersonalOverride(place, COURSE, function, MODEL, TEACHER, kind);
  }
}
