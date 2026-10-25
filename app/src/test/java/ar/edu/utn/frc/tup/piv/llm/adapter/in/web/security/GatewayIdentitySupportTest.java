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
  void anotherServiceIsA401() {
    caller("otro-servicio", SCOPE, null);

    assertUnauthorized();
  }

  @Test
  void theRightServiceWithoutTheScopeIsA401() {
    caller(SERVICE, "llm.evaluation.read", null);

    assertUnauthorized();
  }

  @Test
  void noCallerAtAllIsA401() {
    assertUnauthorized();
  }

  @Test
  void theLocalWorkbenchBypassStillPasses() {
    caller("workbench", "ROLE_WORKBENCH", null);

    assertThat(GatewayIdentitySupport.requireServiceOnly(SERVICE, SCOPE).serviceId())
        .isEqualTo("workbench");
  }

  private static void assertUnauthorized() {
    assertThatThrownBy(() -> GatewayIdentitySupport.requireServiceOnly(SERVICE, SCOPE))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.UNAUTHORIZED));
  }
}
