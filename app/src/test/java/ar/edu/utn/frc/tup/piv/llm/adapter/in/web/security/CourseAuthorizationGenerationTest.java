package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** Quién opera el generador: el usuario con rol PROFESSOR; el servicio, según su docente. */
class CourseAuthorizationGenerationTest {

  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);
  private final CourseAuthorization authorization = new CourseAuthorization(memberships, true);
  private final CallerIdentity actor = new CallerIdentity("u", UUID.randomUUID(), null, null);

  private void membershipIs(String role, String status) {
    when(memberships.membership(any(), any(), any())).thenReturn(new Membership(role, status));
  }

  @ParameterizedTest
  @CsvSource({
    "PROFESSOR,ACTIVE",
    "professor,ACTIVO"
  })
  void anActiveProfessorCanOperateTheGenerator(String role, String status) {
    membershipIs(role, status);

    assertThatCode(() -> authorization.requireGenerationTeacher(UUID.randomUUID(), actor))
        .doesNotThrowAnyException();
  }

  @ParameterizedTest
  @CsvSource({
    "PROFESSOR_READ_ONLY,ACTIVE",
    "TEACHER,ACTIVE",
    "DOCENTE,ACTIVO",
    "GESTOR,ACTIVE",
    "STUDENT,ACTIVE",
    "PROFESSOR,INACTIVE",
    "PROFESSOR,"
  })
  void anyoneElseIsForbidden(String role, String status) {
    membershipIs(role, status);

    assertThatThrownBy(() -> authorization.requireGenerationTeacher(UUID.randomUUID(), actor))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.FORBIDDEN));
  }

  @Test
  void aTeacherArrivingAsAUserIsCheckedAgainstTheCourseByDefault() {
    CallerIdentity user = CallerIdentity.ofUser(UUID.randomUUID(), null, null);
    membershipIs("STUDENT", "ACTIVE");

    assertThatThrownBy(() -> authorization.requireGenerationTeacher(UUID.randomUUID(), user))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.FORBIDDEN));
    verify(memberships).membership(any(), any(), any());
  }

  @Test
  void theMembershipCheckCanBeSwitchedOffOnlyForTheUser() {
    CourseAuthorization relaxed = new CourseAuthorization(memberships, false);
    CallerIdentity user = CallerIdentity.ofUser(UUID.randomUUID(), null, null);
    membershipIs("STUDENT", "ACTIVE");

    assertThatCode(() -> relaxed.requireGenerationTeacher(UUID.randomUUID(), user))
        .doesNotThrowAnyException();
    verify(memberships, never()).membership(any(), any(), any());
    assertThatThrownBy(() -> relaxed.requireGenerationTeacher(UUID.randomUUID(), actor))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void aServiceIdThatLooksLikeTheUserIdIsNotTreatedAsAUser() {
    CourseAuthorization relaxed = new CourseAuthorization(memberships, false);
    UUID id = UUID.randomUUID();
    membershipIs("STUDENT", "ACTIVE");

    assertThatThrownBy(
            () ->
                relaxed.requireGenerationTeacher(
                    UUID.randomUUID(), new CallerIdentity(id.toString(), id, null, null)))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void aDelegatedServiceCallIsStillCheckedAgainstTheCourse() {
    membershipIs("STUDENT", "ACTIVE");

    assertThatThrownBy(() -> authorization.requireGenerationTeacher(UUID.randomUUID(), actor))
        .isInstanceOf(CodedException.class);
    verify(memberships).membership(any(), any(), any());
  }

  @Test
  void theSharedTeacherCheckStaysUnchangedForProfessor() {
    membershipIs("PROFESSOR", "ACTIVE");

    assertThatThrownBy(() -> authorization.requireTeacher(UUID.randomUUID(), actor))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void aMissingCourseOrActorIsForbidden() {
    assertThatThrownBy(() -> authorization.requireGenerationTeacher(null, actor))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> authorization.requireGenerationTeacher(UUID.randomUUID(), null))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(
            () ->
                authorization.requireGenerationTeacher(
                    UUID.randomUUID(), new CallerIdentity("u", null, null, null)))
        .isInstanceOf(CodedException.class);
  }
}
