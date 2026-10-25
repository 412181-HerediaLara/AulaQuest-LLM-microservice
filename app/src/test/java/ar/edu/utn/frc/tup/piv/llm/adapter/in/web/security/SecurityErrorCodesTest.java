package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/** Fija el código y los params con que las guardas de seguridad señalan cada causa. */
class SecurityErrorCodesTest {

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  private static void authenticate(String name, String userId, String... authorities) {
    var token = UsernamePasswordAuthenticationToken.authenticated(
        name, null, java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList());
    token.setDetails(new GatewayCallerDetails(userId, "req-1", "tp-1", Set.of("STUDENT")));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  private static CodedException thrown(Runnable call) {
    var error = catchThrowable(call::run);
    assertThat(error).isInstanceOf(CodedException.class);
    return (CodedException) error;
  }

  @Test
  void withoutIdentityTheCodeIsUnauthenticated() {
    assertThat(thrown(() -> HumanPrincipalSupport.requireUserWithRole("ADMIN")).code())
        .isEqualTo("UNAUTHENTICATED");
  }

  @Test
  void aServiceWithoutDelegatedUserHasAnInvalidDelegatedIdentity() {
    authenticate("admin-service", null, "llm.golden-set.manage");

    assertThat(thrown(() -> HumanPrincipalSupport.requireUserWithRole("ADMIN")).code())
        .isEqualTo("LLM_DELEGATED_IDENTITY_INVALID");
  }

  @Test
  void aUserWithoutTheRoleIsForbidden() {
    UUID user = UUID.randomUUID();
    authenticate(user.toString(), user.toString(), "ROLE_STUDENT");

    assertThat(thrown(() -> HumanPrincipalSupport.requireUserWithRole("ADMIN")).code())
        .isEqualTo("FORBIDDEN");
  }

  @Test
  void courseFailuresCarryTheCourseId() {
    var memberships = mock(CourseMembershipPort.class);
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("STUDENT", "ACTIVE", true, false));
    var authorization = new CourseAuthorization(memberships);
    UUID courseId = UUID.randomUUID();
    var actor = new CallerIdentity("x", UUID.randomUUID(), null, null);

    CodedException notTeacher = thrown(() -> authorization.requireCourseTeacher(courseId, actor));
    CodedException noWrite = thrown(() -> authorization.requireCourseMutation(courseId, actor));
    CodedException noCourse = thrown(() -> authorization.requireCourseTeacher(null, actor));

    assertThat(notTeacher.code()).isEqualTo("LLM_COURSE_NOT_TEACHER");
    assertThat(notTeacher.params()).isEqualTo(Map.of("courseId", courseId.toString()));
    assertThat(noWrite.code()).isEqualTo("FORBIDDEN");
    assertThat(noWrite.params()).isEqualTo(Map.of("courseId", courseId.toString()));
    assertThat(noCourse.params()).isEmpty();
  }

  @Test
  void aMissingLearnerIdIsAValidationErrorOnThatField() {
    authenticate("practice-service", null, "llm.evaluation.read");
    var authorization = new EvaluationReadAuthorization("practice-service", "llm.evaluation.read");

    CodedException error = thrown(() -> authorization.requireLearner(null));

    assertThat(error.code()).isEqualTo("VALIDATION_ERROR");
    assertThat(error.errors()).hasSize(1);
    assertThat(error.errors().get(0))
        .containsEntry("field", "learner_id")
        .containsEntry("code", "VALIDATION_REQUIRED");
  }

  @Test
  void anUntrustedServiceIsUnauthenticatedAndMissingScopeIsForbidden() {
    var authorization = new EvaluationReadAuthorization("practice-service", "llm.evaluation.read");
    authenticate("tutor-service", null, "llm.evaluation.read");
    assertThat(thrown(() -> authorization.requireLearner(UUID.randomUUID())).code())
        .isEqualTo("UNAUTHENTICATED");

    authenticate("practice-service", null, "llm.tutor.interact");
    assertThat(thrown(() -> authorization.requireLearner(UUID.randomUUID())).code())
        .isEqualTo("FORBIDDEN");
    assertThatThrownBy(() -> authorization.requireLearner(UUID.randomUUID()))
        .hasMessage("Falta el scope requerido");
  }
}
