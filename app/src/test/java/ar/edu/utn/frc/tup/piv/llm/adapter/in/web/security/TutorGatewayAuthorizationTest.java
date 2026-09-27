package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import org.springframework.web.server.ResponseStatusException;

class TutorGatewayAuthorizationTest {

  private final TutorGatewayAuthorization authorization =
      new TutorGatewayAuthorization("tutor-service", "tutor:scope");

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private static void authenticate(String service, String scopesHeader, String delegated) {
    List<GrantedAuthority> authorities =
        scopesHeader == null
            ? List.of()
            : List.of(scopesHeader.split("\\s+")).stream()
                .map((String s) -> (GrantedAuthority) new SimpleGrantedAuthority(s))
                .toList();
    var token = UsernamePasswordAuthenticationToken.authenticated(service, null, authorities);
    token.setDetails(new GatewayCallerDetails(delegated, "req-1", "tp-1", Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @Test
  void allowsTheTrustedServiceWithTheRequiredScope() {
    authenticate("tutor-service", "other tutor:scope", UUID.randomUUID().toString());

    var identity = authorization.require();

    assertThat(identity.serviceId()).isEqualTo("tutor-service");
    assertThat(identity.requestId()).isEqualTo("req-1");
    assertThat(identity.traceparent()).isEqualTo("tp-1");
  }

  @Test
  void rejectsAnUntrustedService() {
    authenticate("evil-service", "other tutor:scope", UUID.randomUUID().toString());
    assertUnauthorized(authorization::require);
  }

  @Test
  void rejectsMissingScopes() {
    authenticate("tutor-service", null, UUID.randomUUID().toString());
    assertUnauthorized(authorization::require);
  }

  @Test
  void rejectsMissingScope() {
    authenticate("tutor-service", "something-else", UUID.randomUUID().toString());
    assertUnauthorized(authorization::require);
  }

  @Test
  void rejectsAMissingDelegatedUser() {
    authenticate("tutor-service", "other tutor:scope", null);
    assertForbidden(authorization::require);
  }

  @Test
  void rejectsAnInvalidDelegatedUserUuid() {
    authenticate("tutor-service", "other tutor:scope", "not-a-uuid");
    assertForbidden(authorization::require);
  }

  private static void assertUnauthorized(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
    assertThatThrownBy(callable)
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
  }

  private static void assertForbidden(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
    assertThatThrownBy(callable)
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
  }
}
