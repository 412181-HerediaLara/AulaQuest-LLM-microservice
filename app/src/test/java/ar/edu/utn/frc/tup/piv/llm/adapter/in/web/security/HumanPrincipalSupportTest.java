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

class HumanPrincipalSupportTest {

  private final UUID user = UUID.randomUUID();

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  private void authenticate(String name, String userId, List<String> roles, String... authorities) {
    var token = UsernamePasswordAuthenticationToken.authenticated(
        name,
        null,
        java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList());
    token.setDetails(new GatewayCallerDetails(userId, "req-7", "trace-7", Set.copyOf(roles)));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @Test
  void isHumanCaller_distinguishesUsersFromServicesAndAnonymous() {
    assertThat(HumanPrincipalSupport.isHumanCaller()).isFalse();

    authenticate(user.toString(), user.toString(), List.of("ADMIN"), "ROLE_ADMIN");
    assertThat(HumanPrincipalSupport.isHumanCaller()).isTrue();

    authenticate("backoffice-service", user.toString(), List.of("ADMIN"), "ROLE_ADMIN");
    assertThat(HumanPrincipalSupport.isHumanCaller()).isFalse();

    authenticate("backoffice-service", null, List.of(), "SCOPE_x");
    assertThat(HumanPrincipalSupport.isHumanCaller()).isFalse();
  }

  @Test
  void requireUserWithRole_userWithAllowedRole_returnsHumanActor() {
    authenticate(user.toString(), user.toString(), List.of("PROFESSOR"), "ROLE_PROFESSOR");

    var actor = HumanPrincipalSupport.requireUserWithRole("PROFESSOR", "ADMIN");

    assertThat(actor.delegatedUserId()).isEqualTo(user);
    assertThat(actor.serviceId()).isEqualTo(user.toString());
    assertThat(actor.requestId()).isEqualTo("req-7");
    assertThat(actor.traceparent()).isEqualTo("trace-7");
  }

  @Test
  void requireUserWithRole_acceptsGestorAndReadOnlyProfessorRoles() {
    authenticate(user.toString(), user.toString(), List.of("GESTOR"), "ROLE_GESTOR");
    assertThat(HumanPrincipalSupport.requireUserWithRole("GESTOR").delegatedUserId()).isEqualTo(user);

    authenticate(user.toString(), user.toString(), List.of("PROFESSOR_READ_ONLY"), "ROLE_PROFESSOR_READ_ONLY");
    assertThat(HumanPrincipalSupport.requireUserWithRole("PROFESSOR_READ_ONLY").delegatedUserId())
        .isEqualTo(user);
  }

  @Test
  void requireUserWithRole_acceptsAdminProfessorAndGestorInTeacherRoleSet() {
    for (String role : List.of("ADMIN", "PROFESSOR", "GESTOR")) {
      authenticate(user.toString(), user.toString(), List.of(role), "ROLE_" + role);
      assertThat(HumanPrincipalSupport.requireUserWithRole("GESTOR", "PROFESSOR", "ADMIN")
          .delegatedUserId()).isEqualTo(user);
    }
  }

  @Test
  void requireUserWithRole_withoutAuthentication_is401() {
    assertThatThrownBy(() -> HumanPrincipalSupport.requireUserWithRole("ADMIN"))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.UNAUTHORIZED));
  }

  @Test
  void requireUserWithRole_serviceWithoutUser_is403DelegatedIdentityMissing() {
    authenticate("admin-service", null, List.of(), "llm.golden-set.manage");

    assertThatThrownBy(() -> HumanPrincipalSupport.requireUserWithRole("ADMIN"))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.FORBIDDEN);
          assertThat(e.getMessage()).isEqualTo("Identidad delegada ausente");
        });
  }

  @Test
  void requireUser_userIdDifferentFromPrincipal_is403DelegatedIdentityMissing() {
    authenticate("admin-service", user.toString(), List.of("ADMIN"), "llm.golden-set.manage");

    assertThatThrownBy(HumanPrincipalSupport::requireUser)
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.getMessage()).isEqualTo("Identidad delegada ausente"));
  }

  @Test
  void requireUserWithRole_userWithoutAllowedRole_is403() {
    authenticate(user.toString(), user.toString(), List.of("STUDENT"), "ROLE_STUDENT");

    assertThatThrownBy(() -> HumanPrincipalSupport.requireUserWithRole("ADMIN"))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.FORBIDDEN);
          assertThat(e.getMessage()).isEqualTo("Rol requerido ausente");
        });
  }

  @Test
  void requireUser_nonUuidUserId_is403InvalidIdentity() {
    authenticate("not-a-uuid", "not-a-uuid", List.of("ADMIN"), "ROLE_ADMIN");

    assertThatThrownBy(HumanPrincipalSupport::requireUser)
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.getMessage()).isEqualTo("Identidad delegada inválida"));
  }

  @Test
  void requireUser_rejectsBlankAndUnmatchedDelegatedIds() {
    authenticate(user.toString(), "   ", List.of("ADMIN"), "ROLE_ADMIN");
    assertThatThrownBy(HumanPrincipalSupport::requireUser)
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.FORBIDDEN);
          assertThat(e.getMessage()).isEqualTo("Identidad delegada ausente");
        });

    authenticate(user.toString(), UUID.randomUUID().toString(), List.of("ADMIN"), "ROLE_ADMIN");
    assertThatThrownBy(HumanPrincipalSupport::requireUser)
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.FORBIDDEN);
          assertThat(e.getMessage()).isEqualTo("Identidad delegada ausente");
        });
  }

}
