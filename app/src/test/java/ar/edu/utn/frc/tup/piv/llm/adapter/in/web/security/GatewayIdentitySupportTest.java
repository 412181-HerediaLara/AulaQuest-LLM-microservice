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
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** Consulta de servicio a servicio sin usuario delegado obligatorio (US #4996). */
class GatewayIdentitySupportTest {
  private static final String SERVICE = "courses-service";
  private static final String SCOPE = "llm.evaluation.pending.read";

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private static void caller(String service, String authority, String delegatedUser) {
    var auth =
        new UsernamePasswordAuthenticationToken(
            service, null, List.of(new SimpleGrantedAuthority(authority)));
    auth.setDetails(new GatewayCallerDetails(delegatedUser, "req-1", "tp-1", Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  @Test
  void theRightServiceAndScopeAreEnoughWithoutADelegatedUser() {
    caller(SERVICE, SCOPE, null);

    var identity = GatewayIdentitySupport.requireServiceOnly(SERVICE, SCOPE);

    assertThat(identity.serviceId()).isEqualTo(SERVICE);
    assertThat(identity.delegatedUserId()).isNull();
    assertThat(identity.requestId()).isEqualTo("req-1");
    assertThat(identity.traceparent()).isEqualTo("tp-1");
  }

  @Test
  void aBlankDelegatedUserCountsAsAbsent() {
    caller(SERVICE, SCOPE, "  ");

    assertThat(GatewayIdentitySupport.requireServiceOnly(SERVICE, SCOPE).delegatedUserId()).isNull();
  }

  @Test
  void aValidDelegatedUserIsKept() {
    UUID user = UUID.randomUUID();
    caller(SERVICE, SCOPE, user.toString());

    assertThat(GatewayIdentitySupport.requireServiceOnly(SERVICE, SCOPE).delegatedUserId())
        .isEqualTo(user);
  }

  @Test
  void anInvalidDelegatedUserIsA403() {
    caller(SERVICE, SCOPE, "no-es-un-uuid");

    assertThatThrownBy(() -> GatewayIdentitySupport.requireServiceOnly(SERVICE, SCOPE))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.FORBIDDEN));
  }

  @Test
  void anotherServiceIsA403BecauseItIsAuthenticated() {
    caller("otro-servicio", SCOPE, null);

    assertStatus(HttpStatus.FORBIDDEN);
  }

  @Test
  void theRightServiceWithoutTheScopeIsA403() {
    caller(SERVICE, "llm.evaluation.read", null);

    assertStatus(HttpStatus.FORBIDDEN);
  }

  @Test
  void aHumanOnAServiceOnlyRouteIsA403NotAnExpiredSession() {
    caller(UUID.randomUUID().toString(), "ROLE_USER", null);

    assertStatus(HttpStatus.FORBIDDEN);
  }

  @Test
  void noCallerAtAllIsA401() {
    assertStatus(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void anAnonymousCallerIsA401() {
    SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken(
        "key", "anonymousUser", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));

    assertStatus(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void aDelegatingServiceWithoutTheScopeIsA403() {
    caller("backoffice-service", "llm.other.scope", UUID.randomUUID().toString());

    assertThatThrownBy(() -> GatewayIdentitySupport.requireAdminAndScope(
            SERVICE, SCOPE, Set.of("backoffice-service")))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.FORBIDDEN));
  }

  @Test
  void theLocalWorkbenchBypassStillPasses() {
    caller("workbench", "ROLE_WORKBENCH", null);

    assertThat(GatewayIdentitySupport.requireServiceOnly(SERVICE, SCOPE).serviceId())
        .isEqualTo("workbench");
  }

  private static void assertStatus(HttpStatus expected) {
    assertThatThrownBy(() -> GatewayIdentitySupport.requireServiceOnly(SERVICE, SCOPE))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(expected));
  }
}
