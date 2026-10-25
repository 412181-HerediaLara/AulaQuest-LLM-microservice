package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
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
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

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

  @Test
  void resolvesTheLearnerFromTheBodyWhenTheGatewaySendsNoDelegatedUser() {
    UUID learner = UUID.randomUUID();
    authenticate("tutor-service", "ROLE_MS tutor:scope", null);

    var identity = authorization.requireLearner(learner);

    assertThat(identity.serviceId()).isEqualTo("tutor-service");
    assertThat(identity.delegatedUserId()).isEqualTo(learner);
    assertThat(identity.requestId()).isEqualTo("req-1");
    assertThat(identity.traceparent()).isEqualTo("tp-1");
  }

  @Test
  void treatsABlankDelegatedUserAsAbsentForTheLearner() {
    UUID learner = UUID.randomUUID();
    authenticate("tutor-service", "tutor:scope", " ");

    assertThat(authorization.requireLearner(learner).delegatedUserId()).isEqualTo(learner);
  }

  @Test
  void acceptsADelegatedUserEqualToTheLearner() {
    UUID learner = UUID.randomUUID();
    authenticate("tutor-service", "tutor:scope", learner.toString());

    assertThat(authorization.requireLearner(learner).delegatedUserId()).isEqualTo(learner);
  }

  @Test
  void keepsTheDelegatedUserWhenTheBodyHasNoLearner() {
    UUID delegated = UUID.randomUUID();
    authenticate("tutor-service", "tutor:scope", delegated.toString());

    assertThat(authorization.requireLearner(null).delegatedUserId()).isEqualTo(delegated);
  }

  @Test
  void rejectsADelegatedUserDifferentFromTheLearner() {
    authenticate("tutor-service", "tutor:scope", UUID.randomUUID().toString());
    assertForbidden(() -> authorization.requireLearner(UUID.randomUUID()));
  }

  @Test
  void rejectsAnInvalidDelegatedUserForTheLearner() {
    authenticate("tutor-service", "tutor:scope", "not-a-uuid");
    assertForbidden(() -> authorization.requireLearner(UUID.randomUUID()));
  }

  @Test
  void rejectsAnUntrustedServiceOrMissingScopeForTheLearner() {
    authenticate("evil-service", "tutor:scope", null);
    assertUnauthorized(() -> authorization.requireLearner(UUID.randomUUID()));
    authenticate("tutor-service", "other", null);
    assertUnauthorized(() -> authorization.requireLearner(UUID.randomUUID()));
    SecurityContextHolder.clearContext();
    assertUnauthorized(() -> authorization.requireLearner(UUID.randomUUID()));
  }

  @Test
  void theWorkbenchActsAsTheLearnerLikeTheGatewayPath() {
    UUID learner = UUID.randomUUID();
    authenticate("local-user", "ROLE_WORKBENCH", UUID.randomUUID().toString());

    var identity = authorization.requireLearner(learner);

    assertThat(identity.delegatedUserId()).isEqualTo(learner);
  }

  @Test
  void theWorkbenchKeepsItsLocalUserWithoutALearnerId() {
    UUID workbenchUser = UUID.randomUUID();
    authenticate("local-user", "ROLE_WORKBENCH", workbenchUser.toString());

    var identity = authorization.requireLearner(null);

    assertThat(identity.delegatedUserId()).isEqualTo(workbenchUser);
  }

  private static void assertUnauthorized(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
    assertThatThrownBy(callable)
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.UNAUTHORIZED));
  }

  private static void assertForbidden(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
    assertThatThrownBy(callable)
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN));
  }
}
