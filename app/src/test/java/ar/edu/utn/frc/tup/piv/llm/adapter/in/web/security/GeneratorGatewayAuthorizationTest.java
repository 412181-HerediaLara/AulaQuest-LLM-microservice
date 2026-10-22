package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** Quién puede pedir y revisar generaciones: el docente como usuario o el servicio confiable. */
class GeneratorGatewayAuthorizationTest {
  private static final String TRUSTED = "admin-service";
  private static final String SCOPE = "llm.generator.manage";

  private final GeneratorGatewayAuthorization authorization =
      new GeneratorGatewayAuthorization(TRUSTED, SCOPE);
  private final UUID teacher = UUID.randomUUID();

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private void authenticate(String principal, String delegated, String... authorities) {
    List<GrantedAuthority> granted =
        java.util.Arrays.stream(authorities)
            .<GrantedAuthority>map(SimpleGrantedAuthority::new)
            .toList();
    var token = UsernamePasswordAuthenticationToken.authenticated(principal, null, granted);
    token.setDetails(new GatewayCallerDetails(delegated, "req-1", "tp-1", Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  private void assertRejected(HttpStatus status) {
    assertThatThrownBy(authorization::require)
        .isInstanceOfSatisfying(
            CodedException.class, e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(status));
  }

  @Test
  void aTeacherArrivingAsAUserIsAccepted() {
    authenticate(teacher.toString(), null, "ROLE_PROFESSOR");

    CallerIdentity identity = authorization.require();

    assertThat(identity.delegatedUserId()).isEqualTo(teacher);
    assertThat(identity.user()).isTrue();
    assertThat(identity.requestId()).isEqualTo("req-1");
    assertThat(identity.traceparent()).isEqualTo("tp-1");
  }

  @Test
  void aUserWithoutTeacherRoleIsForbidden() {
    authenticate(teacher.toString(), null, "ROLE_STUDENT");

    assertRejected(HttpStatus.FORBIDDEN);
  }

  @Test
  void onlyTheProfessorRoleOperatesTheGenerator() {
    for (String role : new String[] {"ROLE_TEACHER", "ROLE_DOCENTE", "TEACHER", "DOCENTE"}) {
      authenticate(teacher.toString(), null, role);

      assertRejected(HttpStatus.FORBIDDEN);
    }
  }

  @Test
  void theProfessorRoleIsAcceptedWithOrWithoutPrefix() {
    authenticate(teacher.toString(), null, "professor");

    assertThat(authorization.require().delegatedUserId()).isEqualTo(teacher);
  }

  @Test
  void aReadOnlyProfessorIsForbidden() {
    authenticate(teacher.toString(), null, "ROLE_PROFESSOR_READ_ONLY");

    assertRejected(HttpStatus.FORBIDDEN);
  }

  @Test
  void aPrincipalThatIsNotAUserIdIsUnauthorized() {
    authenticate("some-service", null, "ROLE_PROFESSOR");

    assertRejected(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void aServiceWithoutTheScopeIsUnauthorized() {
    authenticate("practice-service", teacher.toString(), "llm.rag.query");

    assertRejected(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void theTrustedServiceKeepsWorkingWithItsDelegatedTeacher() {
    authenticate(TRUSTED, teacher.toString(), SCOPE);

    CallerIdentity identity = authorization.require();

    assertThat(identity.serviceId()).isEqualTo(TRUSTED);
    assertThat(identity.delegatedUserId()).isEqualTo(teacher);
  }

  @Test
  void theTrustedServiceWithoutDelegatedTeacherIsForbidden() {
    authenticate(TRUSTED, null, SCOPE);

    assertRejected(HttpStatus.FORBIDDEN);
  }

  @Test
  void withoutAnyIdentityTheCallIsUnauthorized() {
    assertRejected(HttpStatus.UNAUTHORIZED);
  }
}
