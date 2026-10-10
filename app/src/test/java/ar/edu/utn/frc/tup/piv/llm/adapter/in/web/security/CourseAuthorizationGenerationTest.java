package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Quién puede operar el generador en un curso: PROFESSOR sí, PROFESSOR_READ_ONLY no. */
class CourseAuthorizationGenerationTest {

  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);
  private final CourseAuthorization authorization = new CourseAuthorization(memberships);
  private final CallerIdentity actor = new CallerIdentity("u", UUID.randomUUID(), null, null);

  private void membershipIs(String role, String status) {
    when(memberships.membership(any(), any(), any())).thenReturn(new Membership(role, status));
  }

  @ParameterizedTest
  @CsvSource({
    "PROFESSOR,ACTIVE",
    "professor,ACTIVO",
    "TEACHER,ACTIVE",
    "DOCENTE,ACTIVO"
  })
  void anActiveTeacherOrProfessorCanOperateTheGenerator(String role, String status) {
    membershipIs(role, status);

    assertThatCode(() -> authorization.requireGenerationTeacher(UUID.randomUUID(), actor))
        .doesNotThrowAnyException();
  }

  @ParameterizedTest
  @CsvSource({
    "PROFESSOR_READ_ONLY,ACTIVE",
    "GESTOR,ACTIVE",
    "STUDENT,ACTIVE",
    "PROFESSOR,INACTIVE",
    "PROFESSOR,"
  })
  void anyoneElseIsForbidden(String role, String status) {
    membershipIs(role, status);

    assertThatThrownBy(() -> authorization.requireGenerationTeacher(UUID.randomUUID(), actor))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
  }

  @Test
  void theSharedTeacherCheckStaysUnchangedForProfessor() {
    membershipIs("PROFESSOR", "ACTIVE");

    assertThatThrownBy(() -> authorization.requireTeacher(UUID.randomUUID(), actor))
        .isInstanceOf(ResponseStatusException.class);
  }

  @Test
  void aMissingCourseOrActorIsForbidden() {
    assertThatThrownBy(() -> authorization.requireGenerationTeacher(null, actor))
        .isInstanceOf(ResponseStatusException.class);
    assertThatThrownBy(() -> authorization.requireGenerationTeacher(UUID.randomUUID(), null))
        .isInstanceOf(ResponseStatusException.class);
    assertThatThrownBy(
            () ->
                authorization.requireGenerationTeacher(
                    UUID.randomUUID(), new CallerIdentity("u", null, null, null)))
        .isInstanceOf(ResponseStatusException.class);
  }
}
