package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** Quién puede consultar el conteo de pendientes de un curso (US #4996). */
class PendingEvaluationAuthorizationTest {
  private static final String SCOPE = "llm.evaluation.pending.read";

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private static void caller(String service, String authority) {
    var auth =
        new UsernamePasswordAuthenticationToken(
            service, null, List.of(new SimpleGrantedAuthority(authority)));
    auth.setDetails(GatewayCallerDetails.empty());
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  @Test
  void aPersonPrincipalIsRejectedBecauseTheCountIsServiceOnly() {
    var user = java.util.UUID.randomUUID();
    var auth =
        new UsernamePasswordAuthenticationToken(
            user.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_PROFESSOR")));
    auth.setDetails(
        new GatewayCallerDetails(user.toString(), "req-1", null, java.util.Set.of("PROFESSOR")));
    SecurityContextHolder.getContext().setAuthentication(auth);

    assertStatus(new PendingEvaluationAuthorization("course-service", SCOPE), HttpStatus.FORBIDDEN);
  }

  @Test
  void aServiceWithoutTheScopeIsRejected() {
    caller("course-service", "llm.rag.query");

    assertStatus(new PendingEvaluationAuthorization("course-service", SCOPE), HttpStatus.FORBIDDEN);
  }

  @Test
  void theConfiguredServiceWithTheScopePasses() {
    caller("courses-service", SCOPE);

    var identity = new PendingEvaluationAuthorization("courses-service", SCOPE).require();

    assertThat(identity.serviceId()).isEqualTo("courses-service");
  }

  /** Sin consumidor acordado nadie consulta: ni un servicio con el scope ni el bypass local. */
  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"  "})
  void withoutAConfiguredServiceEveryCallIsA401(String trustedService) {
    var authorization = new PendingEvaluationAuthorization(trustedService, SCOPE);

    caller("courses-service", SCOPE);
    assertUnauthorized(authorization);
    caller("", SCOPE);
    assertUnauthorized(authorization);
    caller("workbench", "ROLE_WORKBENCH");
    assertUnauthorized(authorization);
  }

  private static void assertUnauthorized(PendingEvaluationAuthorization authorization) {
    assertStatus(authorization, HttpStatus.UNAUTHORIZED);
  }

  private static void assertStatus(PendingEvaluationAuthorization authorization, HttpStatus expected) {
    assertThatThrownBy(authorization::require)
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(expected));
  }
}
