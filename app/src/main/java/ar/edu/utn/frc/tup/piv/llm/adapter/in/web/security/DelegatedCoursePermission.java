package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.p4.authz.AuthzIdentity;
import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.CallerContext;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

/** Completes person authorization for an already authenticated, scoped service delegation. */
@Component
public class DelegatedCoursePermission {
  /** Existing starter evaluator, including its permission cache and failure policy. */
  private final PermissionEvaluator evaluator;
  /** Person authorization rollout mode and signed header names. */
  private final AuthzProperties properties;
  /** Organization validated against the target course. */
  private final OrganizationScopeContext organizations;

  /** @param evaluatorParam official evaluator
   * @param propertiesParam rollout and headers
   * @param organizationsParam trusted course organization */
  public DelegatedCoursePermission(PermissionEvaluator evaluatorParam, AuthzProperties propertiesParam,
      OrganizationScopeContext organizationsParam) {
    evaluator = evaluatorParam;
    properties = propertiesParam;
    organizations = organizationsParam;
  }

  /** Evaluates the same declared permission as the person route, after service/scope checks.
   * OFF and SHADOW retain the existing service contract; ON closes the delegated-person gap.
   * Autonomous jobs and service calls without a person do not acquire a person requirement.
   * @param actor caller already checked by the route's service authorization */
  public void require(CallerIdentity actor) {
    if (actor == null || actor.user() || actor.delegatedUserId() == null
        || properties.getMode() != AuthzProperties.Mode.ON
        || !(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
      return;
    }
    Object selected = attributes.getRequest().getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE);
    if (!(selected instanceof HandlerMethod handler)) {
      return;
    }
    RequirePermission rule = handler.getMethodAnnotation(RequirePermission.class);
    if (rule == null) {
      return;
    }
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    Set<String> scopes = authentication == null ? Set.of() : authentication.getAuthorities().stream()
        .map(GrantedAuthority::getAuthority).collect(Collectors.toUnmodifiableSet());
    CallerContext caller = CallerContext.service(actor.serviceId(), scopes, actor.delegatedUserId(),
        AuthzIdentity.current(properties.getHeaders()));
    evaluator.requireDelegatedActor(caller, organizations.requireOrganizationId(), rule.value(),
        !rule.value().endsWith(".read"));
  }
}
