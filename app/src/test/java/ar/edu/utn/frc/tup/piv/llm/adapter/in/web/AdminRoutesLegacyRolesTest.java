package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.DecisionLogger;
import ar.edu.utn.frc.tup.p4.authz.LegacyAuthorization;
import ar.edu.utn.frc.tup.p4.authz.PermissionAdvisor;
import ar.edu.utn.frc.tup.p4.authz.PermissionCache;
import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricTemplateService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** With the authz starter off, the legacy roles of develop decide the routes that were split off
 * their shared teacher codes: ADMIN passes and the teacher roles do not. */
class AdminRoutesLegacyRolesTest {
  private AdminCalibrationDraftController adminDrafts;
  private RubricTemplateController adminTemplates;

  @BeforeEach
  void setUp() {
    AuthzProperties properties = new AuthzProperties();
    properties.setMode(AuthzProperties.Mode.OFF);
    PermissionCache cache = new PermissionCache(
        user -> { throw new IllegalStateException("the permission source is not used while off"); },
        Clock.systemUTC(), properties.getCache());
    var evaluator = new PermissionEvaluator(
        properties, cache, LegacyAuthorization.headerRoles(), new DecisionLogger());
    var advisor = new PermissionAdvisor(evaluator, properties.getHeaders());

    var draftService = mock(CalibrationDraftService.class);
    when(draftService.listAdmin(anyInt(), anyInt(), anyString(), any()))
        .thenReturn(new CalibrationDraftService.AdminDraftPage(List.of(), 0, 20, 0));
    adminDrafts = proxy(new AdminCalibrationDraftController(draftService), advisor);

    var templates = mock(RubricTemplateService.class);
    when(templates.list()).thenReturn(List.of());
    adminTemplates = proxy(new RubricTemplateController(templates, new GoldenSetAuthorization()), advisor);
  }

  @AfterEach
  void clearContext() {
    RequestContextHolder.resetRequestAttributes();
    SecurityContextHolder.clearContext();
  }

  @Test
  void adminReachesTheAdminOnlyRoutes() {
    callWithRole("ADMIN");

    assertThat(adminDrafts.listDrafts("audit reason", 0, 20, "req-1", null).items()).isEmpty();
    assertThat(adminTemplates.list().items()).isEmpty();
  }

  @Test
  void teacherRolesAreDeniedOnTheAdminOnlyRoutes() {
    for (String role : List.of("PROFESSOR", "GESTOR", "STUDENT")) {
      callWithRole(role);
      assertThatThrownBy(() -> adminDrafts.listDrafts("audit reason", 0, 20, "req-1", null))
          .as(role).isInstanceOf(PermissionDeniedException.class);
      assertThatThrownBy(() -> adminTemplates.list()).as(role).isInstanceOf(PermissionDeniedException.class);
    }
  }

  private void callWithRole(String role) {
    UUID user = UUID.randomUUID();
    var request = new MockHttpServletRequest();
    request.addHeader("X-User-Id", user.toString());
    request.addHeader("X-Principal-Type", "user");
    request.addHeader("X-User-Roles", role);
    request.addHeader("X-Request-Id", "req-1");
    request.addHeader("X-Organization-Id", UUID.randomUUID().toString());
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    var token = UsernamePasswordAuthenticationToken.authenticated(user.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(user.toString(), "req-1", null, Set.of(role)));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @SuppressWarnings("unchecked")
  private static <T> T proxy(T target, PermissionAdvisor advisor) {
    var factory = new ProxyFactory(target);
    factory.setProxyTargetClass(true);
    factory.addAdvisor(advisor);
    return (T) factory.getProxy();
  }
}
