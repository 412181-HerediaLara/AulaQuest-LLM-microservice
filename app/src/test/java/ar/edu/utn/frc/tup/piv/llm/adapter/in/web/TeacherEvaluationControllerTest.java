package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.TeacherEvaluationQuery;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationDetail;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationState;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationSummary;
import ar.edu.utn.frc.tup.piv.llm.application.service.TeacherEvaluationQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.service.TeacherEvaluationQueryService.Filter;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class TeacherEvaluationControllerTest {
  private final TeacherEvaluationQueryService service = mock(TeacherEvaluationQueryService.class);
  private final GoldenSetAuthorization identity = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final TeacherEvaluationController controller =
      new TeacherEvaluationController(service, identity, courses);
  private final UUID course = UUID.randomUUID();
  private final UUID attempt = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("admin-service", UUID.randomUUID(), "r", "t");

  @Test
  void listChecksIdentityThenTeacherThenQueries() {
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    var summary =
        new TeacherEvaluationSummary(
            attempt,
            UUID.randomUUID(),
            TeacherEvaluationState.PUBLISHED,
            Instant.now(),
            new TeacherEvaluationSummary.Outcome(80, null, List.of()),
            new TeacherEvaluationSummary.Deferral(null, null));
    var filter = new Filter("PUBLISHED", 10, 90);
    when(service.list(course, filter, 1, 5))
        .thenReturn(new TeacherEvaluationPage(List.of(summary), 6, 1, 5));

    var response = controller.list(course, new TeacherEvaluationQuery("PUBLISHED", 10, 90, null, 1, 5));

    var order = inOrder(identity, courses, service);
    order.verify(identity).requirePermittedUserOrService();
    order.verify(courses).requireCourseTeacher(course, actor);
    order.verify(service).list(course, filter, 1, 5);
    assertThat(response.total()).isEqualTo(6);
    assertThat(response.items()).hasSize(1);
    assertThat(response.items().get(0).state()).isEqualTo("PUBLISHED");
  }

  @Test
  void aHumanTeacherIsAuthorizedAgainstTheCourseWithTheirOwnIdentity() {
    var human = CallerIdentity.ofUser(UUID.randomUUID(), "r", "t");
    when(identity.requirePermittedUserOrService()).thenReturn(human);
    var filter = new Filter(null, null, null, "UNDER_REVIEW");
    when(service.list(course, filter, 0, 100)).thenReturn(new TeacherEvaluationPage(List.of(), 0, 0, 100));

    var response = controller.list(course, new TeacherEvaluationQuery(null, null, null, "UNDER_REVIEW", 0, 100));

    var order = inOrder(identity, courses, service);
    order.verify(identity).requirePermittedUserOrService();
    order.verify(courses).requireCourseTeacher(course, human);
    order.verify(service).list(course, filter, 0, 100);
    assertThat(response.items()).isEmpty();
  }

  @Test
  void aNonTeacherIsRejectedBeforeLookingForTheAttempt() {
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN)).when(courses).requireCourseTeacher(course, actor);

    assertThatThrownBy(() -> controller.detail(course, attempt, 0, 20))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    assertThatThrownBy(() -> controller.list(course, new TeacherEvaluationQuery(null, null, null, null, null, null)))
        .isInstanceOf(ResponseStatusException.class);
    verifyNoInteractions(service);
  }

  @Test
  void withoutIdentityNothingElseRuns() {
    when(identity.requirePermittedUserOrService()).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));

    assertThatThrownBy(() -> controller.detail(course, attempt, 0, 20))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
    verifyNoInteractions(courses, service);
  }

  @Test
  void detailMapsTheServiceViewAndPropagatesTheNotFound() {
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    var detail =
        new TeacherEvaluationDetail(
            new TeacherEvaluationDetail.Header(
                attempt, course, UUID.randomUUID(), TeacherEvaluationState.RETRY_EXHAUSTED, Instant.now(), null),
            new TeacherEvaluationDetail.Outcome(null, null, null, null),
            new TeacherEvaluationDetail.Versions(null, null, null, null, null, null),
            new TeacherEvaluationDetail.Deferral(5, "PROVIDER_DOWN", null),
            new TeacherEvaluationDetail.Transcript(List.of(), 0, 0, 20),
            List.of());
    when(service.detail(course, attempt, 0, 20)).thenReturn(detail);

    var response = controller.detail(course, attempt, 0, 20);

    assertThat(response.state()).isEqualTo("RETRY_EXHAUSTED");
    assertThat(response.retryCount()).isEqualTo(5);
    assertThat(response.transcript().items()).isEmpty();

    UUID missing = UUID.randomUUID();
    when(service.detail(any(), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
        .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
    assertThatThrownBy(() -> controller.detail(course, missing, 0, 20))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    verify(courses, org.mockito.Mockito.times(2)).requireCourseTeacher(course, actor);
  }
}
