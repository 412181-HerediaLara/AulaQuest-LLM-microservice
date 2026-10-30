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
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

class CourseAuthorizationCoverageTest {

  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);

  @Test
  void rejectsANullCourse() {
    var authorization = TestCourseAuthorization.of(memberships);

    assertForbidden(
        () ->
            authorization.requireCourseTeacher(
                null, new CallerIdentity("x", UUID.randomUUID(), null, null)));
    verify(memberships, never()).membership(any(), any(), any());
  }

  @Test
  void rejectsANullActor() {
    var authorization = TestCourseAuthorization.of(memberships);

    assertForbidden(() -> authorization.requireCourseTeacher(UUID.randomUUID(), null));
    verify(memberships, never()).membership(any(), any(), any());
  }

  @Test
  void rejectsAnActorWithoutDelegatedUser() {
    var authorization = TestCourseAuthorization.of(memberships);

    assertForbidden(
        () ->
            authorization.requireCourseTeacher(
                UUID.randomUUID(), new CallerIdentity("x", null, null, null)));
    verify(memberships, never()).membership(any(), any(), any());
  }

  @Test
  void rejectsWhenMembershipIsNotAnActiveCourseTeacher() {
    var authorization = TestCourseAuthorization.of(memberships);
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("STUDENT", "ACTIVE"));

    assertForbidden(
        () ->
            authorization.requireCourseTeacher(
                UUID.randomUUID(),
                new CallerIdentity("x", UUID.randomUUID(), null, null)));
  }

  @Test
  void allowsActiveTeacherProfessorAndGestor() {
    var authorization = TestCourseAuthorization.of(memberships);
    UUID courseId = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("x", UUID.randomUUID(), null, null);

    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", true, true))
        .thenReturn(new CourseMembershipPort.Membership("GESTOR", "ACTIVE", true, true))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false));

    assertThatCode(() -> authorization.requireCourseTeacher(courseId, actor)).doesNotThrowAnyException();
    assertThatCode(() -> authorization.requireCourseTeacher(courseId, actor)).doesNotThrowAnyException();
    assertThatCode(() -> authorization.requireCourseTeacher(courseId, actor)).doesNotThrowAnyException();
  }

  @Test
  void requireCourseMutationAcceptsActiveTeacherWithCanWrite() {
    var authorization = TestCourseAuthorization.of(memberships);
    UUID courseId = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("x", UUID.randomUUID(), null, null);

    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", true, true))
        .thenReturn(new CourseMembershipPort.Membership("GESTOR", "ACTIVE", true, true));

    assertThatCode(() -> authorization.requireCourseMutation(courseId, actor)).doesNotThrowAnyException();
    assertThatCode(() -> authorization.requireCourseMutation(courseId, actor)).doesNotThrowAnyException();
  }

  @Test
  void requireCourseMutationRejectsProfessorReadOnlyOrCanWriteFalse() {
    var authorization = TestCourseAuthorization.of(memberships);
    UUID courseId = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("x", UUID.randomUUID(), null, null);

    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", true, false))
        .thenReturn(new CourseMembershipPort.Membership("STUDENT", "ACTIVE", true, false));

    assertThatThrownBy(() -> authorization.requireCourseMutation(courseId, actor))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> {
              assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(exception.getMessage())
                  .isEqualTo("El actor no tiene permisos de escritura en este curso");
            });
    assertForbidden(() -> authorization.requireCourseMutation(courseId, actor));
    assertForbidden(() -> authorization.requireCourseMutation(courseId, actor));
  }

  @Test
  void requireCourseMutationRejectsMissingWritePermission() {
    var authorization = TestCourseAuthorization.of(memberships);
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", true, null));

    assertForbidden(() -> authorization.requireCourseMutation(UUID.randomUUID(),
        new CallerIdentity("x", UUID.randomUUID(), null, null)));
  }

  @Test
  void requireCourseMutationRejectsNullInputs() {
    var authorization = TestCourseAuthorization.of(memberships);

    assertForbidden(() -> authorization.requireCourseMutation(null, new CallerIdentity("x", UUID.randomUUID(), null, null)));
    assertForbidden(() -> authorization.requireCourseMutation(UUID.randomUUID(), null));
    assertForbidden(() -> authorization.requireCourseMutation(UUID.randomUUID(), new CallerIdentity("x", null, null, null)));
  }

  private static void assertForbidden(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
    assertThatThrownBy(callable)
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN));
  }

  @Test
  void ragStudentIsSelfScopedAndDoesNotGainTeacherPermissions() {
    UUID course = UUID.randomUUID();
    UUID student = UUID.randomUUID();
    var actor = new CallerIdentity("practice-service", student, null, null);
    var authorization = TestCourseAuthorization.of(memberships);
    when(memberships.membership(course, student, actor))
        .thenReturn(new CourseMembershipPort.Membership("STUDENT", "ACTIVE", true, false));
    assertThat(authorization.requireRagParticipant(course, student, actor)).isTrue();
    assertForbidden(() -> authorization.requireRagParticipant(course, UUID.randomUUID(), actor));
    assertForbidden(() -> authorization.requireRagParticipant(null, student, actor));
    assertForbidden(() -> authorization.requireRagParticipant(course, student, null));
    assertForbidden(() -> authorization.requireCourseTeacher(course, actor));
    when(memberships.membership(course, student, actor))
        .thenReturn(new CourseMembershipPort.Membership("STUDENT", "INACTIVE", false, false));
    assertThatThrownBy(() -> authorization.requireRagParticipant(course, student, actor))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.code()).isEqualTo("LLM_COURSE_NOT_TEACHER"));
    when(memberships.membership(course, student, actor))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "INACTIVE", false, false));
    assertThatThrownBy(() -> authorization.requireRagParticipant(course, student, actor))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.code()).isEqualTo("LLM_COURSE_NOT_TEACHER"));
    when(memberships.membership(course, student, actor))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false));
    assertThat(authorization.requireRagParticipant(course, UUID.randomUUID(), actor)).isFalse();
  }
}
