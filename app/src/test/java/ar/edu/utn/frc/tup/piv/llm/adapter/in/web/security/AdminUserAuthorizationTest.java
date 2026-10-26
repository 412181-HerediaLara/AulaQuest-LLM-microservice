package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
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

/** ADR-027 §7: el front llama por el Gateway con la sesión del usuario, sin backoffice-service. */
class AdminUserAuthorizationTest {
  private static final String SERVICE = "backoffice-service";
  private static final String SCOPE = "llm.golden-set.manage";
  private static final UUID COURSE = UUID.randomUUID();

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private static UUID user(String... roles) {
    UUID userId = UUID.randomUUID();
    var auth =
        new UsernamePasswordAuthenticationToken(
            userId.toString(),
            null,
            java.util.Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList());
    auth.setDetails(new GatewayCallerDetails(null, "req-u", "tp-u", Set.of(), Set.of(roles)));
    SecurityContextHolder.getContext().setAuthentication(auth);
    return userId;
  }

  private static UUID delegatingService() {
    UUID delegated = UUID.randomUUID();
    var auth =
        new UsernamePasswordAuthenticationToken(SERVICE, null, List.of(new SimpleGrantedAuthority(SCOPE)));
    auth.setDetails(new GatewayCallerDetails(delegated.toString(), "req-s", "tp-s", Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(auth);
    return delegated;
  }

  private static void workbench() {
    var auth =
        new UsernamePasswordAuthenticationToken(
            "11111111-1111-1111-1111-111111111111",
            null,
            List.of(new SimpleGrantedAuthority("ROLE_WORKBENCH"), new SimpleGrantedAuthority("ROLE_ADMIN")));
    auth.setDetails(GatewayCallerDetails.empty());
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  private static void assertStatus(Runnable call, HttpStatus status) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            CodedException.class, e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(status));
  }

  @Test
  void aGatewayUserIsResolvedAsAUserIdentity() {
    UUID userId = user("ADMIN");

    var identity = GatewayUserSupport.gatewayUser().orElseThrow();

    assertThat(identity.user()).isTrue();
    assertThat(identity.delegatedUserId()).isEqualTo(userId);
    assertThat(identity.requestId()).isEqualTo("req-u");
    assertThat(identity.traceparent()).isEqualTo("tp-u");
  }

  @Test
  void aServiceOrTheWorkbenchOrNobodyIsNotAGatewayUser() {
    delegatingService();
    assertThat(GatewayUserSupport.gatewayUser()).isEmpty();

    workbench();
    assertThat(GatewayUserSupport.gatewayUser()).isEmpty();

    SecurityContextHolder.clearContext();
    assertThat(GatewayUserSupport.gatewayUser()).isEmpty();
  }

  @Test
  void anAdminUserPassesWithoutTheServiceRule() {
    UUID userId = user("ADMIN");

    var identity =
        GatewayUserSupport.requireAdminUserOr(
            () -> {
              throw new AssertionError("la regla de servicio no aplica a un usuario");
            });

    assertThat(identity.delegatedUserId()).isEqualTo(userId);
  }

  @Test
  void theAdminRoleAlsoCountsWhenItOnlyArrivesAsAnAuthority() {
    UUID userId = UUID.randomUUID();
    var auth =
        new UsernamePasswordAuthenticationToken(
            userId.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(auth);

    assertThat(GatewayUserSupport.requireAdminUserOr(() -> null).delegatedUserId()).isEqualTo(userId);
  }

  @Test
  void aUserWithoutAdminIsA403() {
    user("STUDENT", "PROFESSOR");

    assertStatus(() -> GatewayUserSupport.requireAdminUserOr(() -> null), HttpStatus.FORBIDDEN);
  }

  @Test
  void aServiceKeepsItsPreviousRule() {
    delegatingService();
    var expected = new CallerIdentity(SERVICE, UUID.randomUUID(), "req-s", "tp-s");

    assertThat(GatewayUserSupport.requireAdminUserOr(() -> expected)).isSameAs(expected);
  }

  @Test
  void modelAdminAcceptsAnAdminUserAndTheDelegatingServiceAndRejectsTheRest() {
    var authorization = new GoldenSetAuthorization(SERVICE, SCOPE);

    UUID admin = user("ADMIN");
    assertThat(authorization.requireModelAdmin().delegatedUserId()).isEqualTo(admin);

    UUID delegated = delegatingService();
    assertThat(authorization.requireModelAdmin().delegatedUserId()).isEqualTo(delegated);

    user("PROFESSOR");
    assertStatus(authorization::requireModelAdmin, HttpStatus.FORBIDDEN);

    var other =
        new UsernamePasswordAuthenticationToken("otro-servicio", null, List.of(new SimpleGrantedAuthority(SCOPE)));
    other.setDetails(GatewayCallerDetails.empty());
    SecurityContextHolder.getContext().setAuthentication(other);
    assertStatus(authorization::requireModelAdmin, HttpStatus.UNAUTHORIZED);

    SecurityContextHolder.clearContext();
    assertStatus(authorization::requireModelAdmin, HttpStatus.UNAUTHORIZED);
  }

  @Test
  void anAdminUserManagesAnyCourseWithoutAskingCourses() {
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    var courses = new CourseAuthorization(memberships, true);
    UUID admin = user("ADMIN");

    assertThat(courses.requireCourseManager(COURSE, () -> null).delegatedUserId()).isEqualTo(admin);
    verify(memberships, never()).membership(any(), any(), any());
  }

  @Test
  void anAdminUserCalibratesAnyCourseWithoutAskingCourses() {
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    var courses = new CourseAuthorization(memberships, true);
    user("ADMIN");
    CallerIdentity admin = GatewayUserSupport.gatewayUser().orElseThrow();

    courses.requireCourseTeacher(COURSE, admin);
    courses.requireCourseMutation(COURSE, admin);

    verify(memberships, never()).membership(any(), any(), any());
  }

  @Test
  void anAdminUserStillNeedsACourse() {
    var courses = new CourseAuthorization(mock(CourseMembershipPort.class), true);
    user("ADMIN");
    CallerIdentity admin = GatewayUserSupport.gatewayUser().orElseThrow();

    assertStatus(() -> courses.requireCourseTeacher(null, admin), HttpStatus.FORBIDDEN);
    assertStatus(() -> courses.requireCourseMutation(null, admin), HttpStatus.FORBIDDEN);
  }

  @Test
  void onlyTheAdminOfTheRequestSkipsTheCourseMembership() {
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    var courses = new CourseAuthorization(memberships, true);
    user("ADMIN");
    var otherUser = CallerIdentity.ofUser(UUID.randomUUID(), "req-o", "tp-o");
    var delegatingService = new CallerIdentity(SERVICE, UUID.randomUUID(), "req-s", "tp-s");
    when(memberships.membership(eq(COURSE), any(), any())).thenReturn(new Membership("STUDENT", "ACTIVE"));

    assertStatus(() -> courses.requireCourseTeacher(COURSE, otherUser), HttpStatus.FORBIDDEN);
    assertStatus(() -> courses.requireCourseMutation(COURSE, delegatingService), HttpStatus.FORBIDDEN);
    assertStatus(() -> courses.requireCourseTeacher(COURSE, null), HttpStatus.FORBIDDEN);
  }

  @Test
  void aTeacherUserWithoutAdminIsStillCheckedAgainstCourses() {
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    var courses = new CourseAuthorization(memberships, true);
    UUID teacher = user("PROFESSOR");
    CallerIdentity actor = GatewayUserSupport.gatewayUser().orElseThrow();
    when(memberships.membership(eq(COURSE), eq(teacher), any()))
        .thenReturn(new Membership("PROFESSOR", "ACTIVE", true, true));

    courses.requireCourseTeacher(COURSE, actor);
    courses.requireCourseMutation(COURSE, actor);

    when(memberships.membership(eq(COURSE), eq(teacher), any())).thenReturn(new Membership(null, null));
    assertStatus(() -> courses.requireCourseTeacher(COURSE, actor), HttpStatus.FORBIDDEN);
  }

  @Test
  void withoutASessionAUserIdentityIsCheckedAgainstCourses() {
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    var courses = new CourseAuthorization(memberships, true);
    var actor = CallerIdentity.ofUser(UUID.randomUUID(), "req-w", "tp-w");
    when(memberships.membership(eq(COURSE), any(), any())).thenReturn(new Membership(null, null));

    assertStatus(() -> courses.requireCourseTeacher(COURSE, actor), HttpStatus.FORBIDDEN);
    assertStatus(
        () -> courses.requireCourseTeacher(COURSE, new CallerIdentity("x", null, "req-n", "tp-n", true)),
        HttpStatus.FORBIDDEN);
  }

  @Test
  void anActiveTeacherOfTheCourseManagesIt() {
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    var courses = new CourseAuthorization(memberships, true);
    UUID teacher = user("PROFESSOR");
    when(memberships.membership(eq(COURSE), eq(teacher), any())).thenReturn(new Membership("TEACHER", "ACTIVE"));

    assertThat(courses.requireCourseManager(COURSE, () -> null).delegatedUserId()).isEqualTo(teacher);
  }

  @Test
  void aTeacherOfAnotherCourseIsA403() {
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    var courses = new CourseAuthorization(memberships, true);
    UUID teacher = user("PROFESSOR");
    when(memberships.membership(eq(COURSE), eq(teacher), any())).thenReturn(new Membership(null, null));

    assertStatus(() -> courses.requireCourseManager(COURSE, () -> null), HttpStatus.FORBIDDEN);
  }

  @Test
  void aServiceStillNeedsADelegatedTeacherOfTheCourse() {
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    var courses = new CourseAuthorization(memberships, true);
    UUID delegated = delegatingService();
    var serviceIdentity = new CallerIdentity(SERVICE, delegated, "req-s", "tp-s");
    when(memberships.membership(COURSE, delegated, serviceIdentity))
        .thenReturn(new Membership("DOCENTE", "ACTIVO"));

    assertThat(courses.requireCourseManager(COURSE, () -> serviceIdentity)).isSameAs(serviceIdentity);

    when(memberships.membership(COURSE, delegated, serviceIdentity)).thenReturn(new Membership("ALUMNO", "ACTIVO"));
    assertStatus(() -> courses.requireCourseManager(COURSE, () -> serviceIdentity), HttpStatus.FORBIDDEN);
  }

  @Test
  void theRealTeacherRolesOfCoursesSeeTheCourseAi() {
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    var courses = new CourseAuthorization(memberships, true);
    UUID teacher = user("PROFESSOR");

    for (String role : List.of("PROFESSOR", "GESTOR", "PROFESSOR_READ_ONLY")) {
      when(memberships.membership(eq(COURSE), eq(teacher), any()))
          .thenReturn(new Membership(role, "ACTIVE", true, false));
      assertThat(courses.requireCourseManager(COURSE, () -> null).delegatedUserId()).isEqualTo(teacher);
    }

    when(memberships.membership(eq(COURSE), eq(teacher), any()))
        .thenReturn(new Membership("PROFESSOR", "INACTIVE", true, true));
    assertStatus(() -> courses.requireCourseManager(COURSE, () -> null), HttpStatus.FORBIDDEN);

    when(memberships.membership(eq(COURSE), eq(teacher), any()))
        .thenReturn(new Membership("PROFESSOR", "ACTIVE", false, true));
    assertStatus(() -> courses.requireCourseManager(COURSE, () -> null), HttpStatus.FORBIDDEN);
  }

  @Test
  void onlyATeacherWithWritePermissionChangesTheCourseAi() {
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    var courses = new CourseAuthorization(memberships, true);
    UUID teacher = user("PROFESSOR");

    for (String role : List.of("PROFESSOR", "GESTOR")) {
      when(memberships.membership(eq(COURSE), eq(teacher), any()))
          .thenReturn(new Membership(role, "ACTIVE", true, true));
      assertThat(courses.requireCourseEditor(COURSE, () -> null).delegatedUserId()).isEqualTo(teacher);
    }

    when(memberships.membership(eq(COURSE), eq(teacher), any()))
        .thenReturn(new Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, true));
    CourseMembershipFixtures.assertWriteForbidden(() -> courses.requireCourseEditor(COURSE, () -> null));

    when(memberships.membership(eq(COURSE), eq(teacher), any()))
        .thenReturn(new Membership("PROFESSOR", "ACTIVE", true, false));
    CourseMembershipFixtures.assertWriteForbidden(() -> courses.requireCourseEditor(COURSE, () -> null));

    when(memberships.membership(eq(COURSE), eq(teacher), any())).thenReturn(new Membership("TEACHER", "ACTIVE"));
    CourseMembershipFixtures.assertWriteForbidden(() -> courses.requireCourseEditor(COURSE, () -> null));
  }

  @Test
  void anAdminUserChangesAnyCourseAiWithoutAskingCourses() {
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    var courses = new CourseAuthorization(memberships, true);
    UUID admin = user("ADMIN");

    assertThat(courses.requireCourseEditor(COURSE, () -> null).delegatedUserId()).isEqualTo(admin);
    verify(memberships, never()).membership(any(), any(), any());
  }

  @Test
  void aServiceChangesTheCourseAiOnlyForADelegatedTeacherWithWritePermission() {
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    var courses = new CourseAuthorization(memberships, true);
    UUID delegated = delegatingService();
    var serviceIdentity = new CallerIdentity(SERVICE, delegated, "req-s", "tp-s");
    when(memberships.membership(COURSE, delegated, serviceIdentity))
        .thenReturn(new Membership("PROFESSOR", "ACTIVE", true, true));

    assertThat(courses.requireCourseEditor(COURSE, () -> serviceIdentity)).isSameAs(serviceIdentity);

    when(memberships.membership(COURSE, delegated, serviceIdentity))
        .thenReturn(new Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false));
    CourseMembershipFixtures.assertWriteForbidden(() -> courses.requireCourseEditor(COURSE, () -> serviceIdentity));
  }

  // Decisión del 2026-10-21: los modelos y las keys del sistema de un curso los cambia solo un ADMIN.
  @Test
  void onlyAnAdminUserChangesThePlatformAiOfACourse() {
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    var courses = new CourseAuthorization(memberships, true);
    UUID teacher = user("PROFESSOR");
    when(memberships.membership(eq(COURSE), eq(teacher), any()))
        .thenReturn(new Membership("PROFESSOR", "ACTIVE", true, true));

    assertStatus(() -> courses.requireCourseAiAdmin(COURSE, () -> null), HttpStatus.FORBIDDEN);

    UUID admin = user("ADMIN");
    assertThat(courses.requireCourseAiAdmin(COURSE, () -> null).delegatedUserId()).isEqualTo(admin);
  }

  @Test
  void aServiceKeepsItsDelegatedTeacherRuleForThePlatformAiOfACourse() {
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    var courses = new CourseAuthorization(memberships, true);
    UUID delegated = delegatingService();
    var serviceIdentity = new CallerIdentity(SERVICE, delegated, "req-s", "tp-s");
    when(memberships.membership(COURSE, delegated, serviceIdentity))
        .thenReturn(new Membership("PROFESSOR", "ACTIVE", true, true));

    assertThat(courses.requireCourseAiAdmin(COURSE, () -> serviceIdentity)).isSameAs(serviceIdentity);
  }
}
