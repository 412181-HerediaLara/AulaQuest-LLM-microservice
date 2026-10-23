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

class EvaluationReadAuthorizationTest {

  private final EvaluationReadAuthorization authorization =
      new EvaluationReadAuthorization("practice-service", "llm.evaluation.read");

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
    token.setDetails(new GatewayCallerDetails(delegated, "req-1", "tp-1", Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @Test
  void theTrustedServiceWithScopeActsForTheLearnerInTheQuery() {
    UUID learner = UUID.randomUUID();
    authenticate("practice-service", "llm.evaluation.read", null);

    var identity = authorization.requireLearner(learner);

    assertThat(identity.serviceId()).isEqualTo("practice-service");
    assertThat(identity.delegatedUserId()).isEqualTo(learner);
    assertThat(identity.requestId()).isEqualTo("req-1");
    assertThat(identity.traceparent()).isEqualTo("tp-1");
  }

  @Test
  void principalUserIsRejectedEvenWhenLearnerIdMatchesTheUser() {
    UUID learner = UUID.randomUUID();
    authenticate(learner.toString(), "llm.evaluation.read", learner.toString());

    assertStatus(() -> authorization.requireLearner(learner), HttpStatus.UNAUTHORIZED);
  }

  @Test
  void trustedServiceWithScopeAndNoLearnerReturnsBadRequest() {
    authenticate("practice-service", "llm.evaluation.read", null);

    assertStatus(() -> authorization.requireLearner(null), HttpStatus.BAD_REQUEST);
  }

  @Test
  void aDelegatedUserDifferentFromTheQueriedLearnerDoesNotChangeTheSubject() {
    UUID learner = UUID.randomUUID();
    authenticate("practice-service", "llm.evaluation.read", UUID.randomUUID().toString());

    assertThat(authorization.requireLearner(learner).delegatedUserId()).isEqualTo(learner);
  }

  @Test
  void aMissingLearnerIdIsBadRequest() {
    authenticate("practice-service", "llm.evaluation.read", null);

    assertStatus(() -> authorization.requireLearner(null), HttpStatus.BAD_REQUEST);
  }

  @Test
  void withoutIdentityItIsUnauthorizedEvenWithoutLearnerId() {
    assertStatus(() -> authorization.requireLearner(null), HttpStatus.UNAUTHORIZED);
    assertStatus(() -> authorization.requireLearner(UUID.randomUUID()), HttpStatus.UNAUTHORIZED);
  }

  @Test
  void anUntrustedServiceIsUnauthorized() {
    authenticate("tutor-service", "llm.evaluation.read", null);

    assertStatus(() -> authorization.requireLearner(UUID.randomUUID()), HttpStatus.UNAUTHORIZED);
  }

  @Test
  void theTrustedServiceWithoutTheScopeIsForbidden() {
    authenticate("practice-service", "llm.tutor.interact", null);

    assertStatus(() -> authorization.requireLearner(UUID.randomUUID()), HttpStatus.FORBIDDEN);
  }

  private static void assertStatus(Runnable call, HttpStatus expected) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(expected));
  }
}
