package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/** Authoring authorization must not inherit customized generator settings. */
class AuthoringGatewayAuthorizationTest {
  private static final String PRACTICAL = "practical-challenge-service";
  private static final String SCOPE = "llm.generator.manage";

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void defaultsAreIndependentFromTheGeneratorTrustAndScope() {
    Constructor<?> constructor = AuthoringGatewayAuthorization.class.getDeclaredConstructors()[0];
    String[] values = Arrays.stream(constructor.getParameters())
        .map(parameter -> parameter.getAnnotation(Value.class))
        .map(Value::value)
        .toArray(String[]::new);

    assertThat(values).containsExactly(
        "${llm.authoring.trusted-service:practical-challenge-service}",
        "${llm.authoring.required-scope:llm.generator.manage}");
    assertThat(String.join(" ", values))
        .doesNotContain("llm.generator.trusted-service", "llm.generator.required-scope");
  }

  @Test
  void configuredTrustedServicesCanRestrictTheCaller() {
    AuthoringGatewayAuthorization authorization =
        new AuthoringGatewayAuthorization("other-service", SCOPE);
    authenticate(PRACTICAL, SCOPE, UUID.randomUUID().toString());

    assertThatThrownBy(authorization::require)
        .isInstanceOfSatisfying(
            CodedException.class,
            error -> assertThat(LlmErrorCode.statusOf(error)).isEqualTo(HttpStatus.UNAUTHORIZED));
  }

  @Test
  void configuredTrustedServiceKeepsItsDelegatedTeacher() {
    UUID teacher = UUID.randomUUID();
    AuthoringGatewayAuthorization authorization = new AuthoringGatewayAuthorization(PRACTICAL, SCOPE);
    authenticate(PRACTICAL, SCOPE, teacher.toString());

    assertThat(authorization.require().delegatedUserId()).isEqualTo(teacher);
  }

  private static void authenticate(String service, String scope, String delegated) {
    List<GrantedAuthority> authorities =
        List.of(scope).stream().<GrantedAuthority>map(SimpleGrantedAuthority::new).toList();
    var token = UsernamePasswordAuthenticationToken.authenticated(service, null, authorities);
    token.setDetails(new GatewayCallerDetails(delegated, "req-1", "tp-1", Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
  }
}
