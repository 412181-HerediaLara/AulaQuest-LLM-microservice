package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.assertWriteForbidden;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.readOnlyTeacher;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptApprovalService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

/** El docente aprueba y consulta el prompt detallado de su rúbrica. */
class RubricDetailedPromptControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID VERSION = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null);
  private static final ApprovedDetailedPrompt APPROVED = new ApprovedDetailedPrompt(VERSION, "Evaluá así",
      ApprovedDetailedPrompt.GENERATED, "prompt-draft-v1", new ApprovedDetailedPrompt.Approval(null, Instant.EPOCH));

  private final DetailedPromptApprovalService service = mock(DetailedPromptApprovalService.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final RubricDetailedPromptController controller = new RubricDetailedPromptController(service, auth, courses);

  RubricDetailedPromptControllerTest() {
    when(auth.requirePermittedUserOrService()).thenReturn(ACTOR);
  }

  @Test
  void approvingReturnsWhatWasStored() {
    when(service.approve(any(), any())).thenReturn(Optional.of(APPROVED));

    var response = controller.approve(COURSE, VERSION,
        new RubricDetailedPromptController.ApproveRequest("Evaluá así", UUID.randomUUID()));

    assertThat(response.origin()).isEqualTo("GENERATED");
    assertThat(response.rubricVersionId()).isEqualTo(VERSION);
    verify(courses).requireCourseMutation(COURSE, ACTOR);
  }

  @Test
  void readingShowsTheApprovedPromptToAnyTeacherOfTheCourse() {
    when(service.find(COURSE, VERSION)).thenReturn(Optional.of(APPROVED));

    assertThat(controller.get(COURSE, VERSION).detailedPrompt()).isEqualTo("Evaluá así");
    verify(courses).requireCourseTeacher(COURSE, ACTOR);
  }

  @Test
  void anUnknownVersionOrMissingPromptIsNotFound() {
    when(service.approve(any(), any())).thenReturn(Optional.empty());
    when(service.find(any(), any())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.approve(COURSE, VERSION,
        new RubricDetailedPromptController.ApproveRequest("x", null))).isInstanceOf(ResponseStatusException.class);
    assertThatThrownBy(() -> controller.get(COURSE, VERSION)).isInstanceOf(ResponseStatusException.class);
  }

  @Test
  void aReadOnlyTeacherCannotApprove() {
    var readOnly = new RubricDetailedPromptController(service, auth, readOnlyTeacher());

    assertWriteForbidden(() -> readOnly.approve(COURSE, VERSION,
        new RubricDetailedPromptController.ApproveRequest("x", null)));
    verify(service, never()).approve(any(), any());
  }
}
