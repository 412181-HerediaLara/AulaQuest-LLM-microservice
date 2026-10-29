package ar.edu.utn.frc.tup.piv.llm.moderation.api;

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

class ModerationCorpusAuthorizationTest {

  private final ModerationCorpusAuthorization authorization =
      new ModerationCorpusAuthorization("gateway-service", "llm.moderation-corpus.manage");

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void readerAcceptsAHumanCallerWithoutTheAdminRole() {
    UUID user = UUID.randomUUID();
    var token = UsernamePasswordAuthenticationToken.authenticated(user.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(user.toString(), null, null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);

    assertThat(authorization.requireReader().delegatedUserId()).isEqualTo(user);
  }

  @Test
  void readerKeepsTheAdminAndScopeRuleForServices() {
    var token = UsernamePasswordAuthenticationToken.authenticated(
        "gateway-service", null, List.of(new SimpleGrantedAuthority("llm.moderation-corpus.manage")));
    token.setDetails(new GatewayCallerDetails(
        UUID.randomUUID().toString(), null, null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);

    assertThatThrownBy(authorization::requireReader).isInstanceOf(CodedException.class);
  }

  @Test
  void permittedUserOrManagerAcceptsAHumanCallerWithoutTheAdminRole() {
    UUID user = UUID.randomUUID();
    var token = UsernamePasswordAuthenticationToken.authenticated(user.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(user.toString(), null, null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);

    assertThat(authorization.requirePermittedUserOrManager().delegatedUserId()).isEqualTo(user);
  }

  @Test
  void permittedUserOrManagerKeepsTheAdminAndScopeRuleForServices() {
    var token = UsernamePasswordAuthenticationToken.authenticated(
        "gateway-service", null, List.of(new SimpleGrantedAuthority("llm.moderation-corpus.manage")));
    token.setDetails(new GatewayCallerDetails(
        UUID.randomUUID().toString(), null, null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);

    assertThatThrownBy(authorization::requirePermittedUserOrManager)
        .isInstanceOf(CodedException.class);
  }
}
