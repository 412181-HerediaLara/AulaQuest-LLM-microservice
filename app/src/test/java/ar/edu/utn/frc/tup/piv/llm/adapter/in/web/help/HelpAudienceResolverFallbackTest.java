package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudienceForbiddenException;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/** Resolución de audiencia por autoridades del contexto de seguridad (sin evaluador de permisos). */
class HelpAudienceResolverFallbackTest {

  @AfterEach
  void cleanContext() {
    SecurityContextHolder.clearContext();
  }

  private static void authenticateWith(String authority) {
    SecurityContextHolder.getContext().setAuthentication(
        new UsernamePasswordAuthenticationToken("u", "p", List.of(new SimpleGrantedAuthority(authority))));
  }

  static Stream<Arguments> authorities() {
    return Stream.of(
        Arguments.of("ADMIN", HelpAudience.ADMIN),
        Arguments.of("GESTOR", HelpAudience.GESTOR),
        Arguments.of("ROLE_TEACHER", HelpAudience.PROFESSOR),
        Arguments.of("PROFESSOR", HelpAudience.PROFESSOR),
        Arguments.of("TEACHER", HelpAudience.PROFESSOR),
        Arguments.of("STUDENT", HelpAudience.STUDENT));
  }

  @ParameterizedTest
  @MethodSource("authorities")
  void resolvesTheAudienceFromTheAuthorityName(String authority, HelpAudience expected) {
    authenticateWith(authority);

    assertThat(new HelpAudienceResolver(null, null).resolveAudience()).isEqualTo(expected);
  }

  @Test
  void withoutAuthenticationTheAccessIsForbidden() {
    var resolver = new HelpAudienceResolver(null, null);

    assertThatThrownBy(resolver::resolveAudience).isInstanceOf(HelpAudienceForbiddenException.class);
  }

  @Test
  void anEvaluatorWithoutPropertiesFallsBackToTheAuthorities() {
    authenticateWith("ROLE_STUDENT");

    var resolver = new HelpAudienceResolver(mock(PermissionEvaluator.class), null);

    assertThat(resolver.resolveAudience()).isEqualTo(HelpAudience.STUDENT);
  }

  @Test
  void propertiesWithoutEvaluatorFallBackToTheAuthorities() {
    authenticateWith("ROLE_GESTOR");

    var resolver = new HelpAudienceResolver(null, new AuthzProperties());

    assertThat(resolver.resolveAudience()).isEqualTo(HelpAudience.GESTOR);
  }
}
