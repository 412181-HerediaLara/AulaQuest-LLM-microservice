package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationModelChoicesService;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lectura de los modelos con los que un docente puede calibrar su curso. */
class CalibrationModelControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);

  private final CalibrationModelChoicesService choices = mock(CalibrationModelChoicesService.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final CalibrationModelController controller = new CalibrationModelController(choices, auth, courses);

  CalibrationModelControllerTest() {
    when(auth.requirePermittedUser()).thenReturn(ACTOR);
  }

  @Test
  void listsTheCandidatesWithTheDefaultAfterCheckingTheTeacherOfTheCourse() {
    var candidate = new CalibrationModelChoicesService.Model(UUID.randomUUID(), "groq", "Key 1", "llama", 2,
        CalibrationModelChoicesService.Source.COURSE_ASSIGNED);
    when(choices.choices(COURSE, ACTOR.delegatedUserId())).thenReturn(
        new CalibrationModelChoicesService.Choices(candidate.id(), List.of(candidate)));

    var page = controller.list(COURSE);

    verify(courses).requireCourseTeacher(COURSE, ACTOR);
    assertThat(page.defaultDeploymentId()).isEqualTo(candidate.id());
    assertThat(page.items()).singleElement().satisfies(item -> {
      assertThat(item.id()).isEqualTo(candidate.id());
      assertThat(item.providerKey()).isEqualTo("groq");
      assertThat(item.credentialName()).isEqualTo("Key 1");
      assertThat(item.modelId()).isEqualTo("llama");
      assertThat(item.candidateSlot()).isEqualTo(2);
      assertThat(item.source()).isEqualTo(CalibrationModelChoicesService.Source.COURSE_ASSIGNED);
    });
  }

  @Test
  void withoutADefaultTheFieldIsNull() {
    when(choices.choices(COURSE, ACTOR.delegatedUserId())).thenReturn(new CalibrationModelChoicesService.Choices(null, List.of()));

    var page = controller.list(COURSE);

    assertThat(page.defaultDeploymentId()).isNull();
    assertThat(page.items()).isEmpty();
  }

  @Test
  void aMissingAnswerFromTheServiceIsAnEmptyPageAndNotAnError() {
    var page = controller.list(COURSE);

    assertThat(page.defaultDeploymentId()).isNull();
    assertThat(page.items()).isEmpty();
  }

  @Test
  void someoneWhoIsNotATeacherOfTheCourseNeverReachesTheService() {
    doThrow(new PermissionDeniedException()).when(courses).requireCourseTeacher(COURSE, ACTOR);

    assertThatThrownBy(() -> controller.list(COURSE)).isInstanceOf(PermissionDeniedException.class);
    verifyNoInteractions(choices);
  }
}
