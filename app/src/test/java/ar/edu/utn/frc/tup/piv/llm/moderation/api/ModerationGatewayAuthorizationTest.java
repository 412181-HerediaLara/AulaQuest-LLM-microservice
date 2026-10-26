package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

class ModerationGatewayAuthorizationTest {

  private ModerationGatewayAuthorization authorization;

  @BeforeEach
  void setUp() {
    authorization = new ModerationGatewayAuthorization("chat-service", "llm.moderation.decide", false);
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void allowsWhenSecurityContextHasRequiredAuthority() {
    SecurityContextHolder.getContext()
        .setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(
                "chat-service", null, List.of(new SimpleGrantedAuthority("llm.moderation.decide"))));

    assertThatCode(authorization::requireScope).doesNotThrowAnyException();
  }

  @Test
  void throws401WhenNoAuthentication() {
    assertThatThrownBy(authorization::requireScope)
        .isInstanceOf(CodedException.class)
        .satisfies(
            ex -> {
              CodedException rse = (CodedException) ex;
              assertThat(LlmErrorCode.statusOf(rse)).isEqualTo(HttpStatus.UNAUTHORIZED);
              assertThat(rse.getMessage()).contains("Missing scope: llm.moderation.decide");
              assertThat(rse.code()).isEqualTo("UNAUTHENTICATED");
              assertThat(rse.params()).containsEntry("scope", "llm.moderation.decide");
            });
  }

  @Test
  void throws401WhenScopeIsMissingInContext() {
    SecurityContextHolder.getContext()
        .setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(
                "chat-service", null, List.of(new SimpleGrantedAuthority("other:scope"))));

    assertThatThrownBy(authorization::requireScope)
        .isInstanceOf(CodedException.class)
        .satisfies(
            ex -> {
              CodedException rse = (CodedException) ex;
              assertThat(LlmErrorCode.statusOf(rse)).isEqualTo(HttpStatus.UNAUTHORIZED);
            });
  }

  @Test
  void allowsInWorkbenchMode() {
    ModerationGatewayAuthorization workbenchAuth =
        new ModerationGatewayAuthorization("chat-service", "llm.moderation.decide", true);
    assertThatCode(workbenchAuth::requireScope).doesNotThrowAnyException();
  }
}
