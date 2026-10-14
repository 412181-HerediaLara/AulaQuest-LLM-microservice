package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class GatewayRoleAdminAuthorizationAdapterTest {
  private final GatewayRoleAdminAuthorizationAdapter adapter = new GatewayRoleAdminAuthorizationAdapter();

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void acceptsAdminRoleOnlyForTheMatchingHumanPrincipal() {
    UUID userId = UUID.randomUUID();
    setPrincipal(userId.toString(), userId.toString(), Set.of("ADMIN"));

    assertThat(adapter.isAdmin(userId, new CallerIdentity("user", userId, "req", null))).isTrue();
  }

  @Test
  void rejectsAdminRoleOnADelegatingServicePrincipal() {
    UUID userId = UUID.randomUUID();
    setPrincipal("calibration-service", userId.toString(), Set.of("ADMIN"));

    assertThat(adapter.isAdmin(userId, new CallerIdentity("service", userId, "req", null))).isFalse();
  }

  private void setPrincipal(String name, String authenticatedUser, Set<String> roles) {
    var auth = UsernamePasswordAuthenticationToken.authenticated(name, null, java.util.List.of());
    auth.setDetails(new GatewayCallerDetails(authenticatedUser, "req", null, roles));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }
}
