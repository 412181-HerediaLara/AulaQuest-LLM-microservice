package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.authz.AuthzIdentity;
import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudienceForbiddenException;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class HelpAudienceResolverTest {

  @AfterEach
  void cleanContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void resolvesAdminWhenEvaluatorAcceptsAdminPermission() {
    PermissionEvaluator evaluator = mock(PermissionEvaluator.class);
    AuthzProperties properties = new AuthzProperties();
    doNothing().when(evaluator).require(any(), eq(HelpAudienceResolver.PERMISSION_HELP_ADMIN), any());

    var resolver = new HelpAudienceResolver(evaluator, properties);
    assertThat(resolver.resolveAudience()).isEqualTo(HelpAudience.ADMIN);
  }

  @Test
  void resolvesGestorWhenAdminFailsAndGestorPasses() {
    PermissionEvaluator evaluator = mock(PermissionEvaluator.class);
    AuthzProperties properties = new AuthzProperties();
    doThrow(new PermissionDeniedException())
        .when(evaluator).require(any(), eq(HelpAudienceResolver.PERMISSION_HELP_ADMIN), any());
    doNothing().when(evaluator).require(any(), eq(HelpAudienceResolver.PERMISSION_HELP_GESTOR), any());

    var resolver = new HelpAudienceResolver(evaluator, properties);
    assertThat(resolver.resolveAudience()).isEqualTo(HelpAudience.GESTOR);
  }

  @Test
  void resolvesProfessorWhenAdminAndGestorFailAndProfessorPasses() {
    PermissionEvaluator evaluator = mock(PermissionEvaluator.class);
    AuthzProperties properties = new AuthzProperties();
    doThrow(new PermissionDeniedException())
        .when(evaluator).require(any(), eq(HelpAudienceResolver.PERMISSION_HELP_ADMIN), any());
    doThrow(new PermissionDeniedException())
        .when(evaluator).require(any(), eq(HelpAudienceResolver.PERMISSION_HELP_GESTOR), any());
    doNothing().when(evaluator).require(any(), eq(HelpAudienceResolver.PERMISSION_HELP_PROFESSOR), any());

    var resolver = new HelpAudienceResolver(evaluator, properties);
    assertThat(resolver.resolveAudience()).isEqualTo(HelpAudience.PROFESSOR);
  }

  @Test
  void resolvesStudentWhenOnlyStudentPasses() {
    PermissionEvaluator evaluator = mock(PermissionEvaluator.class);
    AuthzProperties properties = new AuthzProperties();
    doThrow(new PermissionDeniedException())
        .when(evaluator).require(any(), eq(HelpAudienceResolver.PERMISSION_HELP_ADMIN), any());
    doThrow(new PermissionDeniedException())
        .when(evaluator).require(any(), eq(HelpAudienceResolver.PERMISSION_HELP_GESTOR), any());
    doThrow(new PermissionDeniedException())
        .when(evaluator).require(any(), eq(HelpAudienceResolver.PERMISSION_HELP_PROFESSOR), any());
    doNothing().when(evaluator).require(any(), eq(HelpAudienceResolver.PERMISSION_HELP_STUDENT), any());

    var resolver = new HelpAudienceResolver(evaluator, properties);
    assertThat(resolver.resolveAudience()).isEqualTo(HelpAudience.STUDENT);
  }

  @Test
  void throwsHelpAudienceForbiddenExceptionWhenAllEvaluatorProbesFail() {
    PermissionEvaluator evaluator = mock(PermissionEvaluator.class);
    AuthzProperties properties = new AuthzProperties();
    doThrow(new PermissionDeniedException())
        .when(evaluator).require(any(), any(), any());

    var resolver = new HelpAudienceResolver(evaluator, properties);
    assertThatThrownBy(resolver::resolveAudience)
        .isInstanceOf(HelpAudienceForbiddenException.class);
  }

  @Test
  void fallbackResolvesFromSecurityContextAuthoritiesWhenEvaluatorAbsent() {
    var resolver = new HelpAudienceResolver(null, null);

    SecurityContextHolder.getContext().setAuthentication(
        new UsernamePasswordAuthenticationToken("user", "pass", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    assertThat(resolver.resolveAudience()).isEqualTo(HelpAudience.ADMIN);

    SecurityContextHolder.getContext().setAuthentication(
        new UsernamePasswordAuthenticationToken("user", "pass", List.of(new SimpleGrantedAuthority("ROLE_GESTOR"))));
    assertThat(resolver.resolveAudience()).isEqualTo(HelpAudience.GESTOR);

    SecurityContextHolder.getContext().setAuthentication(
        new UsernamePasswordAuthenticationToken("user", "pass", List.of(new SimpleGrantedAuthority("ROLE_PROFESSOR"))));
    assertThat(resolver.resolveAudience()).isEqualTo(HelpAudience.PROFESSOR);

    SecurityContextHolder.getContext().setAuthentication(
        new UsernamePasswordAuthenticationToken("user", "pass", List.of(new SimpleGrantedAuthority("ROLE_STUDENT"))));
    assertThat(resolver.resolveAudience()).isEqualTo(HelpAudience.STUDENT);

    SecurityContextHolder.getContext().setAuthentication(
        new UsernamePasswordAuthenticationToken("user", "pass", List.of(new SimpleGrantedAuthority("ROLE_UNKNOWN"))));
    assertThatThrownBy(resolver::resolveAudience)
        .isInstanceOf(HelpAudienceForbiddenException.class);
  }
}
