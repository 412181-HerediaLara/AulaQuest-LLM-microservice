package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.DeferredEvaluationSummaryService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.DeferredEvaluationSummary;
import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class DeferredEvaluationSummaryControllerTest {
  private final UUID courseId = UUID.randomUUID();
  private final CallerIdentity actor =
      new CallerIdentity("gateway", UUID.randomUUID(), "request-id", null);

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void allowsAnActiveCourseTeacherAndReturnsAggregateSummary() {
    var summary = mock(DeferredEvaluationSummaryService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = new DeferredEvaluationSummaryController(summary, identity, courses);
    setRoles(Set.of("TEACHER"));
    var aggregate = new DeferredEvaluationSummary(
        2, OffsetDateTime.now(), 0, OffsetDateTime.now());
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(summary.summarize(courseId)).thenReturn(aggregate);

    var response = controller.summarize(courseId);

    assertThat(response.pendingCount()).isEqualTo(2);
    assertThat(response.hasRetryExhausted()).isFalse();
    verify(courses).requireCourseTeacher(courseId, actor);
  }

  @Test
  void allowsAnInstitutionalAdminWithoutCourseMembership() {
    var summary = mock(DeferredEvaluationSummaryService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = new DeferredEvaluationSummaryController(summary, identity, courses);
    setRoles(Set.of("ADMIN", "TEACHER"));
    var aggregate = new DeferredEvaluationSummary(0, null, 1, OffsetDateTime.now());
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(summary.summarize(courseId)).thenReturn(aggregate);

    var response = controller.summarize(courseId);

    assertThat(response.retryExhaustedCount()).isEqualTo(1);
    assertThat(response.hasRetryExhausted()).isTrue();
    verify(courses, never()).requireCourseTeacher(courseId, actor);
  }

  private void setRoles(Set<String> roles) {
    var authentication = UsernamePasswordAuthenticationToken.authenticated(
        actor.delegatedUserId().toString(), null, java.util.List.of());
    authentication.setDetails(
        new GatewayCallerDetails(actor.delegatedUserId().toString(), "request-id", null, roles));
    SecurityContextHolder.getContext().setAuthentication(authentication);
  }
}
