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
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

class GoldenSetAuthorizationTest {

  private final GoldenSetAuthorization authorization =
      new GoldenSetAuthorization("gateway-service", "llm:admin", "llm:templates");

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
    org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
  }

  @Test
  void courseDelegationChecksThePersonAfterTheServiceScopeWithoutChangingGlobalAuthority() {
    var delegated = org.mockito.Mockito.mock(DelegatedCoursePermission.class);
    var guarded = new GoldenSetAuthorization("gateway-service", "llm:admin", "llm:templates",
        "llm.institutional-calibration.manage", "", delegated);
    var request = new org.springframework.mock.web.MockHttpServletRequest("GET", "/api/llm/courses/"
        + UUID.randomUUID() + "/golden-sets");
    org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
        new org.springframework.web.context.request.ServletRequestAttributes(request));
    authenticateAs("gateway-service", "llm:admin", UUID.randomUUID().toString());
    guarded.require();
    org.mockito.Mockito.verify(delegated).require(org.mockito.ArgumentMatchers.any());
    org.mockito.Mockito.reset(delegated);
    authenticateAs("gateway-service", "wrong", UUID.randomUUID().toString());
    assertUnauthorized(guarded::require);
    org.mockito.Mockito.verifyNoInteractions(delegated);
    request.setRequestURI("/api/llm/admin/provider-credentials");
    authenticateAs("gateway-service", "llm:admin", UUID.randomUUID().toString());
    guarded.require();
    org.mockito.Mockito.verifyNoInteractions(delegated);
  }

  private static void authenticateAs(String service, String scopesHeader, String delegated) {
    authenticateAs(service, scopesHeader, delegated, null);
  }

  private static void authenticateAs(
      String service, String scopesHeader, String delegated, String rolesHeader) {
    List<GrantedAuthority> authorities =
        scopesHeader == null
            ? List.of()
            : List.of(scopesHeader.split("\\s+")).stream()
                .map((String s) -> (GrantedAuthority) new SimpleGrantedAuthority(s))
                .toList();
    var token = UsernamePasswordAuthenticationToken.authenticated(service, null, authorities);
    Set<String> roles =
        rolesHeader == null
            ? Set.of()
            : Set.of(rolesHeader.split(",")).stream().map(String::trim).collect(java.util.stream.Collectors.toSet());
    token.setDetails(new GatewayCallerDetails(delegated, null, null, Set.of(), roles));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @Test
  void allowsTheTrustedServiceWithTheEvaluationScope() {
    authenticateAs("gateway-service", "llm:admin other", UUID.randomUUID().toString());

    var identity = authorization.require();

    assertThat(identity.serviceId()).isEqualTo("gateway-service");
    assertThat(identity.delegatedUserId()).isNotNull();
  }

  @Test
  void teacherRouteCanUseTrustedServiceWithDelegatedTeacher() {
    UUID delegatedTeacher = UUID.randomUUID();
    authenticateAs("gateway-service", "llm:admin", delegatedTeacher.toString());

    var identity = authorization.requirePermittedUserOrService();

    assertThat(identity.serviceId()).isEqualTo("gateway-service");
    assertThat(identity.delegatedUserId()).isEqualTo(delegatedTeacher);
  }

  @Test
  void allowsTemplateManagersWithTheirOwnScope() {
    authenticateAs("gateway-service", "llm:templates", UUID.randomUUID().toString());

    var identity = authorization.requireTemplateManager();

    assertThat(identity.serviceId()).isEqualTo("gateway-service");
  }

  @Test
  void templateRouteCanUseTrustedServiceWithItsDedicatedScope() {
    UUID delegatedAdmin = UUID.randomUUID();
    authenticateAs("gateway-service", "llm:templates", delegatedAdmin.toString());

    var identity = authorization.requirePermittedUserOrTemplateManager();

    assertThat(identity.delegatedUserId()).isEqualTo(delegatedAdmin);
  }

  @Test
  void adminReaderAcceptsAHumanCallerWithoutTheAdminRole() {
    UUID user = UUID.randomUUID();
    var token = UsernamePasswordAuthenticationToken.authenticated(user.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(user.toString(), null, null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);

    var identity = authorization.requireAdminReader();

    assertThat(identity.delegatedUserId()).isEqualTo(user);
  }

  @Test
  void permittedUserAcceptsAHumanCallerWithoutAnyLegacyRole() {
    UUID user = UUID.randomUUID();
    authenticateAs(user.toString(), null, user.toString());

    assertThat(authorization.requirePermittedUser().delegatedUserId()).isEqualTo(user);
    assertThat(authorization.requirePermittedUserOrService().delegatedUserId()).isEqualTo(user);
    assertThat(authorization.requirePermittedConsumptionActor().delegatedUserId()).isEqualTo(user);
  }

  @Test
  void permittedUserRejectsAServiceCaller() {
    authenticateAs("gateway-service", "llm:admin", UUID.randomUUID().toString());

    assertForbidden(authorization::requirePermittedUser);
  }

  @Test
  void permittedConsumptionActorKeepsTheAdminAndScopeRuleForServices() {
    authenticateAs("gateway-service", "llm:admin", UUID.randomUUID().toString(), "ADMIN");
    assertThat(authorization.requirePermittedConsumptionActor().serviceId())
        .isEqualTo("gateway-service");

    authenticateAs("gateway-service", "llm:admin", UUID.randomUUID().toString());
    assertForbidden(authorization::requirePermittedConsumptionActor);
  }

  @Test
  void adminReaderKeepsTheServiceRuleForServiceCallers() {
    authenticateAs("gateway-service", "llm:admin", UUID.randomUUID().toString());
    assertThat(authorization.requireAdminReader().serviceId()).isEqualTo("gateway-service");

    authenticateAs("other", "llm:admin", UUID.randomUUID().toString());
    assertUnauthorized(authorization::requireAdminReader);
  }

  @Test
  void requireRejectsAnUntrustedService() {
    authenticateAs("other", "llm:admin", UUID.randomUUID().toString());
    assertUnauthorized(authorization::require);
  }

  @Test
  void requireRejectsMissingScopes() {
    authenticateAs("gateway-service", null, UUID.randomUUID().toString());
    assertUnauthorized(authorization::require);
  }

  @Test
  void requireRejectsAWrongScope() {
    authenticateAs("gateway-service", "llm:templates", UUID.randomUUID().toString());
    assertUnauthorized(authorization::require);
  }

  @Test
  void requireRejectsAMissingDelegatedUser() {
    authenticateAs("gateway-service", "llm:admin", null);
    assertForbidden(authorization::require);
  }

  @Test
  void requireRejectsAnInvalidDelegatedUserUuid() {
    authenticateAs("gateway-service", "llm:admin", "nope");
    assertForbidden(authorization::require);
  }

  @Test
  void requireTemplateManagerRejectsTheEvaluationScope() {
    authenticateAs("gateway-service", "llm:admin", UUID.randomUUID().toString());
    assertUnauthorized(authorization::requireTemplateManager);
  }

  @Test
  void institutionalReaderAcceptsAProfessorBecauseTheRoutePermissionDecidesTheRole() {
    UUID user = UUID.randomUUID();
    var token = UsernamePasswordAuthenticationToken.authenticated(user.toString(), null, List.of());
    token.setDetails(
        new GatewayCallerDetails(user.toString(), null, null, Set.of(), Set.of("PROFESSOR")));
    SecurityContextHolder.getContext().setAuthentication(token);

    assertThat(authorization.requireInstitutionalReader().delegatedUserId()).isEqualTo(user);
  }

  @Test
  void institutionalReaderKeepsTheAdminAndScopeRuleForServiceCallers() {
    authenticateAs(
        "gateway-service", "llm.institutional-calibration.manage", UUID.randomUUID().toString());
    assertForbidden(authorization::requireInstitutionalReader);

    authenticateAs(
        "gateway-service",
        "llm.institutional-calibration.manage",
        UUID.randomUUID().toString(),
        "ADMIN");
    assertThat(authorization.requireInstitutionalReader().serviceId()).isEqualTo("gateway-service");

    authenticateAs("gateway-service", "llm:admin", UUID.randomUUID().toString(), "ADMIN");
    assertUnauthorized(authorization::requireInstitutionalReader);
  }

  @Test
  void institutionalWriterAcceptsAHumanWithoutTheLegacyAdminRole() {
    UUID user = UUID.randomUUID();
    var token = UsernamePasswordAuthenticationToken.authenticated(user.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(user.toString(), null, null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);

    assertThat(authorization.requireInstitutionalWriter().delegatedUserId()).isEqualTo(user);
    assertThat(authorization.requireInstitutionalReader().delegatedUserId()).isEqualTo(user);
  }

  @Test
  void institutionalWriterKeepsTheAdminAndScopeRuleForServiceCallers() {
    authenticateAs(
        "gateway-service", "llm.institutional-calibration.manage", UUID.randomUUID().toString());
    assertForbidden(authorization::requireInstitutionalWriter);

    authenticateAs(
        "gateway-service",
        "llm.institutional-calibration.manage",
        UUID.randomUUID().toString(),
        "ADMIN");
    assertThat(authorization.requireInstitutionalWriter().serviceId()).isEqualTo("gateway-service");

    authenticateAs("other-service", "llm.institutional-calibration.manage",
        UUID.randomUUID().toString(), "ADMIN");
    assertUnauthorized(authorization::requireInstitutionalWriter);
  }

  @Test
  void aDelegatingServiceStillWritesTheInstitutionalGoldenSet() {
    UUID delegatedAdmin = UUID.randomUUID();
    authenticateAs("backoffice-service", "llm.institutional-calibration.manage", delegatedAdmin.toString());

    assertThat(delegating.requireInstitutionalWriter().delegatedUserId()).isEqualTo(delegatedAdmin);
  }

  @Test
  void permittedUserOrServiceAcceptsAHumanWithoutAnyRole() {
    UUID user = UUID.randomUUID();
    var token = UsernamePasswordAuthenticationToken.authenticated(user.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(user.toString(), null, null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);

    assertThat(authorization.requirePermittedUserOrService().delegatedUserId()).isEqualTo(user);
  }

  @Test
  void permittedUserOrServiceKeepsTheServiceRule() {
    UUID delegated = UUID.randomUUID();
    authenticateAs("gateway-service", "llm:admin", delegated.toString());
    var identity = authorization.requirePermittedUserOrService();
    assertThat(identity.serviceId()).isEqualTo("gateway-service");
    assertThat(identity.delegatedUserId()).isEqualTo(delegated);

    authenticateAs("gateway-service", "llm:templates", UUID.randomUUID().toString());
    assertUnauthorized(authorization::requirePermittedUserOrService);

    authenticateAs("other", "llm:admin", UUID.randomUUID().toString());
    assertUnauthorized(authorization::requirePermittedUserOrService);
  }

  @Test
  void permittedUserOrServiceRejectsAMissingIdentity() {
    assertUnauthorized(authorization::requirePermittedUserOrService);
  }

  @Test
  void requireInstitutionalManagerRequiresAdminRole() {
    authenticateAs(
        "gateway-service",
        "llm.institutional-calibration.manage",
        UUID.randomUUID().toString());
    assertForbidden(authorization::requireInstitutionalManager);

    authenticateAs(
        "gateway-service",
        "llm.institutional-calibration.manage",
        UUID.randomUUID().toString(),
        "USER, ADMIN");
    var identity = authorization.requireInstitutionalManager();
    assertThat(identity.serviceId()).isEqualTo("gateway-service");
  }

  private final GoldenSetAuthorization delegating =
      new GoldenSetAuthorization(
          "backoffice-service",
          "llm:admin",
          "llm:templates",
          "llm.institutional-calibration.manage",
          " backoffice-service , ");

  @Test
  void aDelegatingServiceIsAcceptedAsAdminForTheInstitutionalCalibration() {
    UUID teacher = UUID.randomUUID();
    authenticateAs("backoffice-service", "llm.institutional-calibration.manage", teacher.toString());

    var identity = delegating.requireInstitutionalManager();

    assertThat(identity.serviceId()).isEqualTo("backoffice-service");
    assertThat(identity.delegatedUserId()).isEqualTo(teacher);
  }

  @Test
  void institutionalRouteCanUseDelegatingServiceWithItsDedicatedScope() {
    UUID delegatedAdmin = UUID.randomUUID();
    authenticateAs("backoffice-service", "llm.institutional-calibration.manage", delegatedAdmin.toString());

    var identity = delegating.requirePermittedUserOrInstitutionalManager();

    assertThat(identity.delegatedUserId()).isEqualTo(delegatedAdmin);
  }

  @Test
  void aServiceOutsideTheDelegatingListKeepsTheAdminRequirement() {
    authenticateAs(
        "other-service", "llm.institutional-calibration.manage", UUID.randomUUID().toString());
    assertForbidden(delegating::requireInstitutionalManager);
  }

  @Test
  void aDelegatingServiceWithoutDelegatedUserIsForbidden() {
    authenticateAs("backoffice-service", "llm.institutional-calibration.manage", null);
    assertForbidden(delegating::requireInstitutionalManager);
  }

  @Test
  void aDelegatingServiceWithAnInvalidDelegatedUserIsForbidden() {
    authenticateAs("backoffice-service", "llm.institutional-calibration.manage", "not-a-uuid");
    assertForbidden(delegating::requireInstitutionalManager);
  }

  @Test
  void aDelegatingServiceWithoutTheGroupScopeIsUnauthorized() {
    authenticateAs("backoffice-service", "llm:admin", UUID.randomUUID().toString());
    assertUnauthorized(delegating::requireInstitutionalManager);
  }

  @Test
  void anAdminRoleStillWorksWhenDelegationIsConfigured() {
    authenticateAs(
        "backoffice-service",
        "llm.institutional-calibration.manage",
        UUID.randomUUID().toString(),
        "ADMIN");
    assertThat(delegating.requireInstitutionalManager().serviceId()).isEqualTo("backoffice-service");
  }

  @Test
  void theDelegationDoesNotOpenOtherAdminOnlyEndpoints() {
    authenticateAs("backoffice-service", "llm:admin", UUID.randomUUID().toString());
    assertForbidden(delegating::requireAdmin);
  }

  @Test
  void withoutDelegatingServicesNobodyIsPromotedToAdmin() {
    authenticateAs(
        "gateway-service",
        "llm.institutional-calibration.manage",
        UUID.randomUUID().toString());
    assertForbidden(authorization::requireInstitutionalManager);
  }

  @Test
  void delegatingServicesAreParsedAndValidated() {
    assertThat(GatewayIdentitySupport.parseServices(null)).isEmpty();
    assertThat(GatewayIdentitySupport.parseServices("  ")).isEmpty();
    assertThat(GatewayIdentitySupport.parseServices("a-service, b-service"))
        .containsExactlyInAnyOrder("a-service", "b-service");
    assertThatThrownBy(() -> GatewayIdentitySupport.parseServices("ok, Bad Service"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Bad Service");
    assertThatThrownBy(
            () -> new GoldenSetAuthorization("s", "a", "b", "c", "bad id"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static void assertUnauthorized(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
    assertThatThrownBy(callable)
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.UNAUTHORIZED));
  }

  private static void assertForbidden(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
    assertThatThrownBy(callable)
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN));
  }
}
