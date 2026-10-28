package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class RagGatewayAuthorizationTest {

  private final RagGatewayAuthorization authorization =
      new RagGatewayAuthorization("gateway-service", "llm.rag.manage");

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void permittedMaterialManagerAcceptsAHumanCallerWithoutTeacherRoles() {
    UUID user = UUID.randomUUID();
    var token = UsernamePasswordAuthenticationToken.authenticated(user.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(user.toString(), null, null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);

    assertThat(authorization.requirePermittedMaterialManager().delegatedUserId()).isEqualTo(user);
    assertThatThrownBy(authorization::requirePermittedMaterialManager).isInstanceOf(CodedException.class);
  }

  @Test
  void permittedMaterialManagerKeepsTheScopeRuleForServices() {
    var token = UsernamePasswordAuthenticationToken.authenticated(
        "gateway-service", null, List.of(new SimpleGrantedAuthority("llm.rag.manage")));
    token.setDetails(new GatewayCallerDetails(
        UUID.randomUUID().toString(), null, null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);

    assertThat(authorization.requirePermittedMaterialManager().serviceId())
        .isEqualTo("gateway-service");
  }
}
