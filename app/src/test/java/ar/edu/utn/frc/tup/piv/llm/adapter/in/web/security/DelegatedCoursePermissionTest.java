package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.DecisionLogger;
import ar.edu.utn.frc.tup.p4.authz.LegacyAuthorization;
import ar.edu.utn.frc.tup.p4.authz.PermissionCache;
import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.authz.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

/** Uses the released starter evaluator, not a mock of its permission decision. */
class DelegatedCoursePermissionTest {
  private final UUID organization = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private final AtomicReference<Set<String>> grants = new AtomicReference<>(Set.of("llm.budget.write"));
  private final AtomicReference<UUID> sourceOrganization = new AtomicReference<>(organization);
  private final AtomicInteger loads = new AtomicInteger();
  private final AuthzProperties properties = new AuthzProperties();
  private final OrganizationScopeContext scope = new OrganizationScopeContext("on");
  private final CallerIdentity actor = new CallerIdentity("backoffice-service", teacher, "delegated-test", null);
  private PermissionCache cache;
  private DelegatedCoursePermission permission;

  @BeforeEach
  void prepare() throws Exception {
    properties.setMode(AuthzProperties.Mode.ON);
    cache = new PermissionCache(user -> {
      loads.incrementAndGet();
      return new PermissionSnapshot(user, sourceOrganization.get(), 1, grants.get());
    }, Clock.systemUTC(), properties.getCache());
    permission = new DelegatedCoursePermission(new PermissionEvaluator(properties, cache,
        LegacyAuthorization.headerRoles(), new DecisionLogger()), properties, scope);
    var request = new MockHttpServletRequest();
    request.addHeader("X-Principal-Type", "service");
    request.addHeader("X-Service-Id", actor.serviceId());
    request.addHeader("X-Delegated-User", teacher.toString());
    request.addHeader("X-Request-Id", "delegated-test");
    request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE,
        new HandlerMethod(new Handler(), Handler.class.getMethod("command")));
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
        actor.serviceId(), null, List.of(new SimpleGrantedAuthority("llm.golden-set.manage"))));
  }

  @AfterEach
  void clear() {
    RequestContextHolder.resetRequestAttributes();
    SecurityContextHolder.clearContext();
  }

  @Test
  void delegatedPermissionCanBeGrantedAndRevokedWithoutChangingCourseMembership() {
    try (var ignored = scope.bindOrganization(organization)) {
      assertThatCode(() -> permission.require(actor)).doesNotThrowAnyException();
      grants.set(Set.of());
      cache.invalidateAll();
      assertThatThrownBy(() -> permission.require(actor)).isInstanceOf(PermissionDeniedException.class);
    }
  }

  @Test
  void anotherOrganizationCannotSupplyTheDelegatedGrant() {
    sourceOrganization.set(UUID.randomUUID());
    try (var ignored = scope.bindOrganization(organization)) {
      assertThatThrownBy(() -> permission.require(actor))
          .isInstanceOfAny(PermissionDeniedException.class, ResourceNotFoundException.class);
    }
  }

  @Test
  void enforcingDelegationRequiresATrustedOrganization() {
    assertThatThrownBy(() -> permission.require(actor))
        .isInstanceOf(OrganizationScopeContext.OrganizationScopeUnavailableException.class);
  }

  @Test
  void offShadowHumansAndAutonomousServicesKeepTheirExistingAuthorization() {
    for (var mode : List.of(AuthzProperties.Mode.OFF, AuthzProperties.Mode.SHADOW)) {
      properties.setMode(mode);
      permission.require(actor);
    }
    properties.setMode(AuthzProperties.Mode.ON);
    permission.require(CallerIdentity.ofUser(teacher, "human", null));
    permission.require(new CallerIdentity("backoffice-service", null, "autonomous", null));
    permission.require(null);
    assertThat(loads.get()).isZero();
  }

  @Test
  void freshnessFollowsTheDeclaredSensitivityNotThePermissionName() throws Exception {
    var evaluator = org.mockito.Mockito.mock(PermissionEvaluator.class);
    var declared = new DelegatedCoursePermission(evaluator, properties, scope);
    try (var ignored = scope.bindOrganization(organization)) {
      declared.require(actor);
      selectHandler("sensitiveCommand");
      declared.require(actor);
    }
    var order = org.mockito.Mockito.inOrder(evaluator);
    order.verify(evaluator).requireDelegatedActor(
        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(organization),
        org.mockito.ArgumentMatchers.eq("llm.budget.write"), org.mockito.ArgumentMatchers.eq(false));
    order.verify(evaluator).requireDelegatedActor(
        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(organization),
        org.mockito.ArgumentMatchers.eq("llm.budget.write"), org.mockito.ArgumentMatchers.eq(true));
  }

  @Test
  void aRouteWithoutDeclaredPermissionIsNotEvaluated() throws Exception {
    selectHandler("undeclared");
    try (var ignored = scope.bindOrganization(organization)) {
      permission.require(actor);
    }
    assertThat(loads.get()).isZero();
  }

  private void selectHandler(String method) throws NoSuchMethodException {
    ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes()).getRequest()
        .setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE,
            new HandlerMethod(new Handler(), Handler.class.getMethod(method)));
  }

  public static class Handler {
    @RequirePermission(value = "llm.budget.write", legacyRoles = {"PROFESSOR"})
    public void command() { }

    @RequirePermission(value = "llm.budget.write", legacyRoles = {"PROFESSOR"}, sensitive = true)
    public void sensitiveCommand() { }

    public void undeclared() { }
  }
}
