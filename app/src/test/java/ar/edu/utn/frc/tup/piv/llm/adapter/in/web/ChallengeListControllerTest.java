package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.ChallengeResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeListPort.ChallengeSummary;
import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeListService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class ChallengeListControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final CallerIdentity TEACHER = new CallerIdentity("gateway", UUID.randomUUID(), null, null);

  private final ChallengeListService service = mock(ChallengeListService.class);
  private final GoldenSetAuthorization identity = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final ChallengeListController controller = new ChallengeListController(service, identity, courses);

  @Test
  void authorizesTheTeacherBeforeListingEveryChallengeOfTheCourse() {
    var all = List.of(
        new ChallengeSummary(UUID.randomUUID(), "Publicado", "PUBLISHED"),
        new ChallengeSummary(UUID.randomUUID(), "Borrador", "DRAFT"));
    when(identity.requirePermittedUser()).thenReturn(TEACHER);
    when(service.list(COURSE, TEACHER)).thenReturn(all);

    assertThat(controller.list(COURSE).items())
        .extracting(ChallengeResponse::title, ChallengeResponse::status)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple("Publicado", "PUBLISHED"),
            org.assertj.core.groups.Tuple.tuple("Borrador", "DRAFT"));

    var order = inOrder(identity, courses, service);
    order.verify(identity).requirePermittedUser();
    order.verify(courses).requireCourseTeacher(COURSE, TEACHER);
    order.verify(service).list(COURSE, TEACHER);
  }

  @Test
  void aCallerWithoutHumanTeacherIdentityNeverReachesTheService() {
    when(identity.requirePermittedUser())
        .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Falta identidad"));

    assertThatThrownBy(() -> controller.list(COURSE)).isInstanceOf(ResponseStatusException.class);

    verify(service, never()).list(COURSE, TEACHER);
    verify(courses, never()).requireCourseTeacher(COURSE, TEACHER);
  }

  @Test
  void aTeacherOfAnotherCourseIsRejectedBeforeCallingChallenges() {
    when(identity.requirePermittedUser()).thenReturn(TEACHER);
    doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "No es docente del curso"))
        .when(courses).requireCourseTeacher(COURSE, TEACHER);

    assertThatThrownBy(() -> controller.list(COURSE)).isInstanceOf(ResponseStatusException.class);

    verify(service, never()).list(COURSE, TEACHER);
  }

  @Test
  void anUnavailableChallengesServiceSurfacesAs503() {
    when(identity.requirePermittedUser()).thenReturn(TEACHER);
    when(service.list(COURSE, TEACHER))
        .thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Desafíos no está disponible"));

    assertThatThrownBy(() -> controller.list(COURSE))
        .isInstanceOfSatisfying(ResponseStatusException.class,
            ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
  }
}
