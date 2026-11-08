package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** El chat del agente es solo del alumno activo del curso. */
class ActiveStudentAuthorizationTest {
  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);
  private final ActiveStudentAuthorization authorization =
      new ActiveStudentAuthorization(TestCourseAuthorization.of(memberships), memberships);
  private final UUID course = UUID.randomUUID();
  private final CallerIdentity student = new CallerIdentity("x", UUID.randomUUID(), null, null);

  @Test
  void anActiveStudentOfTheCourseIsLetIn() {
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("STUDENT", "ACTIVE"));

    assertThat(authorization.require(course, student)).isSameAs(student);
  }

  @Test
  void aTeacherOrAnActorWithoutAPersonIsRejected() {
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE"));

    assertForbidden(student);
    assertForbidden(new CallerIdentity("x", null, null, null));
  }

  private void assertForbidden(CallerIdentity actor) {
    assertThatThrownBy(() -> authorization.require(course, actor))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.FORBIDDEN));
  }
}
