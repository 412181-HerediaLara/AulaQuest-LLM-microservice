package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

class CalibrationVerificationAuthorizationTest {

  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);
  private final CalibrationVerificationAuthorization authorization =
      new CalibrationVerificationAuthorization(new CourseAuthorization(memberships));
  private final UUID user = UUID.randomUUID();

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private void authenticateUser(String role) {
    var token = UsernamePasswordAuthenticationToken.authenticated(
        user.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_" + role)));
    token.setDetails(new GatewayCallerDetails(user.toString(), "req-c", "tp-c", Set.of(role)));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  private static void authenticateServiceWithoutUser() {
    var token = UsernamePasswordAuthenticationToken.authenticated(
        "calibration-service", null, List.of(new SimpleGrantedAuthority("calibration:scope")));
    token.setDetails(new GatewayCallerDetails(null, "req-c", "tp-c", Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @Test
  void requireHumanAcceptsProfessorGestorReadOnlyAndAdmin() {
    for (String role : List.of("PROFESSOR", "GESTOR", "PROFESSOR_READ_ONLY", "ADMIN")) {
      authenticateUser(role);
      assertThat(authorization.requireHuman().delegatedUserId()).isEqualTo(user);
    }
  }

  @Test
  void requireHumanRejectsNoIdentityWith401AndInsufficientRoleWith403() {
    assertStatus(authorization::requireHuman, HttpStatus.UNAUTHORIZED);
    authenticateUser("STUDENT");
    assertStatus(authorization::requireHuman, HttpStatus.FORBIDDEN);
  }

  @Test
  void requireHumanRejectsServiceWithoutUserWith403() {
    authenticateServiceWithoutUser();
    assertStatus(authorization::requireHuman, HttpStatus.FORBIDDEN);
  }

  @Test
  void requireHumanAdminAllowsAdminOnly() {
    authenticateUser("ADMIN");
    assertThat(authorization.requireHumanAdmin().delegatedUserId()).isEqualTo(user);
    authenticateUser("PROFESSOR");
    assertStatus(authorization::requireHumanAdmin, HttpStatus.FORBIDDEN);
  }

  @Test
  void requireHumanAdminRejectsNoIdentityWith401AndServiceWithoutUserWith403() {
    assertStatus(authorization::requireHumanAdmin, HttpStatus.UNAUTHORIZED);
    authenticateServiceWithoutUser();
    assertStatus(authorization::requireHumanAdmin, HttpStatus.FORBIDDEN);
  }

  @Test
  void requireCourseTeacherAcceptsProfessorAndGestorWithActiveMembership() {
    UUID course = UUID.randomUUID();
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE"))
        .thenReturn(new CourseMembershipPort.Membership("GESTOR", "ACTIVE"));

    authenticateUser("PROFESSOR");
    assertThat(authorization.requireCourseTeacher(course).delegatedUserId()).isEqualTo(user);
    authenticateUser("GESTOR");
    assertThat(authorization.requireCourseTeacher(course).delegatedUserId()).isEqualTo(user);
    verify(memberships, org.mockito.Mockito.times(2)).membership(any(), any(), any());
  }

  @Test
  void requireCourseTeacherAllowsReadOnlyTeacherForReading() {
    UUID course = UUID.randomUUID();
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false));
    authenticateUser("PROFESSOR_READ_ONLY");

    assertThat(authorization.requireCourseTeacher(course).delegatedUserId()).isEqualTo(user);
  }

  @Test
  void requireCourseTeacherRejectsMissingIdentityInvalidRoleAndNonTeacherMembership() {
    UUID course = UUID.randomUUID();
    assertStatus(() -> authorization.requireCourseTeacher(course), HttpStatus.UNAUTHORIZED);
    authenticateUser("STUDENT");
    assertStatus(() -> authorization.requireCourseTeacher(course), HttpStatus.FORBIDDEN);
    authenticateUser("PROFESSOR");
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("STUDENT", "ACTIVE"));
    assertStatus(() -> authorization.requireCourseTeacher(course), HttpStatus.FORBIDDEN);
  }

  @Test
  void requireCourseTeacherRejectsServiceWithoutUserWith403() {
    authenticateServiceWithoutUser();
    assertStatus(() -> authorization.requireCourseTeacher(UUID.randomUUID()), HttpStatus.FORBIDDEN);
  }

  private static void assertStatus(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable call, HttpStatus expected) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(expected));
  }
}
