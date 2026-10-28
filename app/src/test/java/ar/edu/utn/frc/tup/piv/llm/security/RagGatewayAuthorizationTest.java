package ar.edu.utn.frc.tup.piv.llm.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RagGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

class RagGatewayAuthorizationTest {
  private static final String TRUSTED_SERVICE = "practice-service";
  private static final String REQUIRED_SCOPE = "llm.rag.query";

  private final RagGatewayAuthorization authorization =
      new RagGatewayAuthorization(TRUSTED_SERVICE, REQUIRED_SCOPE);

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private static void authenticate(String service, String scopesHeader, String delegated) {
    List<GrantedAuthority> authorities =
        scopesHeader == null
            ? List.of()
            : List.of(scopesHeader.split("\\s+")).stream()
                .map((String s) -> (GrantedAuthority) new SimpleGrantedAuthority(s))
                .toList();
    var token = UsernamePasswordAuthenticationToken.authenticated(service, null, authorities);
    token.setDetails(new GatewayCallerDetails(delegated, null, null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  private static void authenticateAsWorkbench(UUID workbenchUser) {
    var authorities =
        List.<GrantedAuthority>of(
            new SimpleGrantedAuthority("ROLE_WORKBENCH"),
            new SimpleGrantedAuthority(REQUIRED_SCOPE));
    var token =
        UsernamePasswordAuthenticationToken.authenticated(
            workbenchUser.toString(), null, authorities);
    token.setDetails(
        new GatewayCallerDetails(workbenchUser.toString(), null, null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @Test
  void workbenchBypassResolvesTheWorkbenchUser() {
    UUID workbenchUser = UUID.randomUUID();
    authenticateAsWorkbench(workbenchUser);

    var actor = authorization.require();

    assertThat(actor.delegatedUserId()).isEqualTo(workbenchUser);
  }

  @Test
  void acceptsATrustedServiceWithTheRequiredScope() {
    UUID delegatedUser = UUID.randomUUID();
    authenticate(TRUSTED_SERVICE, "llm.tutor.interact llm.rag.query", delegatedUser.toString());

    var actor = authorization.require();

    assertThat(actor.serviceId()).isEqualTo(TRUSTED_SERVICE);
    assertThat(actor.delegatedUserId()).isEqualTo(delegatedUser);
  }

  @Test
  void rejectsAnUntrustedServiceId() {
    authenticate("another-service", REQUIRED_SCOPE, UUID.randomUUID().toString());

    assertThatThrownBy(authorization::require)
        .isInstanceOf(CodedException.class)
        .satisfies(
            ex -> {
              var rse = (CodedException) ex;
              assertThat(LlmErrorCode.statusOf(rse))
                  .isEqualTo(org.springframework.http.HttpStatus.UNAUTHORIZED);
              assertThat(rse.getMessage()).isEqualTo("Falta el permiso requerido");
            });
  }

  @Test
  void rejectsATrustedServiceWithoutTheRequiredScope() {
    authenticate(TRUSTED_SERVICE, "llm.tutor.interact", UUID.randomUUID().toString());

    assertThatThrownBy(authorization::require)
        .isInstanceOf(CodedException.class)
        .satisfies(
            ex -> {
              var rse = (CodedException) ex;
              assertThat(LlmErrorCode.statusOf(rse))
                  .isEqualTo(org.springframework.http.HttpStatus.UNAUTHORIZED);
              assertThat(rse.getMessage()).isEqualTo("Falta el permiso requerido");
            });
  }

  @Test
  void rejectsATrustedServiceWithNullScopes() {
    authenticate(TRUSTED_SERVICE, null, UUID.randomUUID().toString());

    assertThatThrownBy(authorization::require)
        .isInstanceOf(CodedException.class)
        .satisfies(
            ex -> {
              var rse = (CodedException) ex;
              assertThat(LlmErrorCode.statusOf(rse))
                  .isEqualTo(org.springframework.http.HttpStatus.UNAUTHORIZED);
              assertThat(rse.getMessage()).isEqualTo("Falta el permiso requerido");
            });
  }

  @Test
  void rejectsAMissingDelegatedUser() {
    authenticate(TRUSTED_SERVICE, REQUIRED_SCOPE, null);

    assertThatThrownBy(authorization::require)
        .isInstanceOf(CodedException.class)
        .satisfies(
            ex -> {
              var rse = (CodedException) ex;
              assertThat(LlmErrorCode.statusOf(rse))
                  .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN);
              assertThat(rse.getMessage()).isEqualTo("Identidad delegada ausente");
            });
  }

  @Test
  void rejectsANonUuidDelegatedUser() {
    authenticate(TRUSTED_SERVICE, REQUIRED_SCOPE, "not-a-uuid");

    assertThatThrownBy(authorization::require)
        .isInstanceOf(CodedException.class)
        .satisfies(
            ex -> {
              var rse = (CodedException) ex;
              assertThat(LlmErrorCode.statusOf(rse))
                  .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN);
              assertThat(rse.getMessage()).isEqualTo("Identidad delegada inválida");
            });
  }

  @Test
  void learnerRequiresAnExplicitMatchingDelegationNotAnIdentityFromTheBody() {
    UUID learner = UUID.randomUUID();
    authenticate(TRUSTED_SERVICE, REQUIRED_SCOPE, null);
    assertThatThrownBy(() -> authorization.requireLearner(learner)).isInstanceOf(CodedException.class);
    authenticate(TRUSTED_SERVICE, REQUIRED_SCOPE, UUID.randomUUID().toString());
    assertThatThrownBy(() -> authorization.requireLearner(learner)).isInstanceOf(CodedException.class);
    authenticate(TRUSTED_SERVICE, REQUIRED_SCOPE, learner.toString());
    assertThat(authorization.requireLearner(learner).delegatedUserId()).isEqualTo(learner);
    assertThatThrownBy(() -> authorization.requireLearner(null)).isInstanceOf(CodedException.class);
  }

  /** Usuario con su sesión del Gateway, como lo deja el filtro: X-User-Id y X-User-Roles. */
  private static void authenticateHuman(UUID user, String role) {
    var token =
        UsernamePasswordAuthenticationToken.authenticated(
            user.toString(), null, List.<GrantedAuthority>of(new SimpleGrantedAuthority("ROLE_" + role)));
    token.setDetails(new GatewayCallerDetails(user.toString(), "req-1", "tp-1", Set.of(role)));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @Test
  void aTeacherWithHisOwnSessionManagesMaterialWithoutTheServiceScope() {
    UUID teacher = UUID.randomUUID();
    authenticateHuman(teacher, "PROFESSOR");

    var actor = authorization.requirePermittedMaterialManager();

    assertThat(actor.user()).isTrue();
    assertThat(actor.delegatedUserId()).isEqualTo(teacher);
    // El chat no se abre a humanos: sigue exigiendo el servicio con scope.
    assertThatThrownBy(authorization::require)
        .isInstanceOfSatisfying(CodedException.class, ex ->
            assertThat(LlmErrorCode.statusOf(ex))
                .isEqualTo(org.springframework.http.HttpStatus.UNAUTHORIZED));
  }

  @Test
  void theWorkbenchUserStillManagesMaterialThroughItsBypass() {
    // El usuario sintético de workbench no trae X-User-Roles: no debe caer en la rama humana.
    UUID workbenchUser = UUID.randomUUID();
    authenticateAsWorkbench(workbenchUser);

    var actor = authorization.requirePermittedMaterialManager();

    assertThat(actor.delegatedUserId()).isEqualTo(workbenchUser);
    assertThat(actor.user()).isFalse();
  }

  @Test
  void aStudentWithHisOwnSessionCannotManageMaterial() {
    authenticateHuman(UUID.randomUUID(), "STUDENT");

    assertThatThrownBy(authorization::requirePermittedMaterialManager)
        .isInstanceOfSatisfying(CodedException.class, ex ->
            assertThat(LlmErrorCode.statusOf(ex))
                .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
  }

  @Test
  void aServiceStillNeedsItsScopeToManageMaterial() {
    UUID delegated = UUID.randomUUID();
    authenticate(TRUSTED_SERVICE, REQUIRED_SCOPE, delegated.toString());
    assertThat(authorization.requirePermittedMaterialManager().serviceId()).isEqualTo(TRUSTED_SERVICE);

    authenticate(TRUSTED_SERVICE, "llm.tutor.interact", delegated.toString());
    assertThatThrownBy(authorization::requirePermittedMaterialManager)
        .isInstanceOfSatisfying(CodedException.class, ex ->
            assertThat(LlmErrorCode.statusOf(ex))
                .isEqualTo(org.springframework.http.HttpStatus.UNAUTHORIZED));
  }

  @Test
  void studentChatDoesNotInheritTheWorkbenchBypass() {
    UUID learner = UUID.randomUUID();
    authenticateAsWorkbench(learner);
    assertThatThrownBy(() -> authorization.requireLearner(learner)).isInstanceOf(CodedException.class);
  }
}
