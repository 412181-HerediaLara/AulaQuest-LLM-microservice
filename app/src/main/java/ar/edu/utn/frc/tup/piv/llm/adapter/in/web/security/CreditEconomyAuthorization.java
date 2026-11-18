package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.p4.authz.AuthzIdentity;
import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import ar.edu.utn.frc.tup.p4.authz.PermissionSource;
import ar.edu.utn.frc.tup.p4.authz.PermissionCache;
import ar.edu.utn.frc.tup.p4.authz.LegacyAuthorization;
import ar.edu.utn.frc.tup.p4.authz.DecisionLogger;
import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.authz.UsersUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

/** Fresh human permissions and mandatory ownership, independent of legacy roles. */
@Component
public class CreditEconomyAuthorization {
  /** Official effective permission evaluator. */
  private final PermissionSource source;
  /** Enforced mode and trusted headers. */
  private final AuthzProperties properties;
  /** Trusted organization context. */
  private final OrganizationScopeContext organizations;
  /** Persisted Courses ownership. */
  private final CourseOrganizationQueryPort owners;
  /** Current Courses membership. */
  private final CourseMembershipPort memberships;

  /** @param sourceParam official effective permission source
   * @param propertiesParam enforcement mode
   * @param organizationsParam trusted tenant
   * @param ownersParam verified Courses owners
   * @param membershipsParam current Courses membership */
  public CreditEconomyAuthorization(PermissionSource sourceParam, AuthzProperties propertiesParam,
      OrganizationScopeContext organizationsParam, CourseOrganizationQueryPort ownersParam, CourseMembershipPort membershipsParam) {
    source = sourceParam;
    properties = propertiesParam;
    organizations = organizationsParam;
    owners = ownersParam;
    memberships = membershipsParam;
  }

  /** @param course target cohort
   * @param permission required effective capability
   * @param membership NONE, READ, WRITE, SELF or TEACHER_OR_ADMIN
   * @return verified human and tenant; no M2M delegation is implied */
  public Access require(UUID course, String permission, Membership membership) {
    if (!HumanPrincipalSupport.isHumanCaller()) {
      throw LlmErrorCode.FORBIDDEN.exception("La integración de servicio requiere un contrato autorizado");
    }
    CallerIdentity actor = GatewayUserSupport.requireHumanAccount();
    if (properties.getMode() != AuthzProperties.Mode.ON) {
      throw LlmErrorCode.FORBIDDEN.exception("La economía requiere autorización efectiva habilitada");
    }
    UUID organization = organizations.requireOrganizationId();
    if (owners.find(course).filter(organization::equals).isEmpty()) {
      throw LlmErrorCode.NOT_FOUND.exception("Recurso inexistente");
    }
    var identity = requireIdentity(actor, organization);
    var snapshot = source.load(identity.userId());
    if (snapshot == null) {
      throw new UsersUnavailableException();
    }
    var evaluator = new PermissionEvaluator(properties,
        new PermissionCache(ignored -> snapshot, java.time.Clock.systemUTC(), properties.getCache()),
        LegacyAuthorization.headerRoles(), new DecisionLogger());
    evaluator.require(identity, permission, new String[0], true);
    requireDeclaredPermission(evaluator);
    if (membership != Membership.NONE && !(membership == Membership.TEACHER_OR_ADMIN && administrator())) {
      var current = memberships.membership(course, actor.delegatedUserId(), actor);
      boolean valid = current != null && switch (membership) {
        case READ, TEACHER_OR_ADMIN -> current.isActiveCourseTeacher();
        case WRITE -> current.canMutate();
        case SELF -> current.isActiveStudent();
        case NONE -> false;
      };
      if (!valid) {
        throw LlmErrorCode.FORBIDDEN.exception("La membresía no autoriza esta operación económica");
      }
    }
    return new Access(new CreditProvenancePort.Scope(organization, course), actor);
  }

  /** @param course target cohort
   * @param permission effective administrative permission
   * @return verified institutional administrator */
  public Access requireAdmin(UUID course, String permission) {
    var access = require(course, permission, Membership.NONE);
    if (!administrator()) {
      throw LlmErrorCode.FORBIDDEN.exception("Rol de administración requerido");
    }
    return access;
  }

  /**
   * @return true when the Gateway asserted the institutional ADMIN role
   *     for the caller
   */
  private static boolean administrator() {
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    return GatewayIdentitySupport.detailsOf(authentication).userRoles().contains("ADMIN");
  }

  private AuthzIdentity requireIdentity(CallerIdentity actor, UUID organization) {
    var identity = AuthzIdentity.current(properties.getHeaders());
    if (identity.excluded() || !identity.valid() || !actor.delegatedUserId().equals(identity.userId())
        || !organization.equals(identity.organizationId())) {
      throw LlmErrorCode.FORBIDDEN.exception("Identidad económica inconsistente");
    }
    if (identity.requestId() == null || identity.traceparent() == null) {
      throw new IllegalArgumentException("Economic operations require correlation headers");
    }
    return identity;
  }

  private void requireDeclaredPermission(PermissionEvaluator evaluator) {
    if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
        && attributes.getRequest().getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE) instanceof HandlerMethod handler) {
      var rule = handler.getMethodAnnotation(RequirePermission.class);
      if (rule != null) {
        evaluator.require(AuthzIdentity.current(properties.getHeaders()), rule.value(), new String[0], true);
        return;
      }
    }
    throw LlmErrorCode.FORBIDDEN.exception("Falta el contrato de autorización de la operación");
  }

  /**
   * Required Courses authority in addition to the effective capability.
   * TEACHER_OR_ADMIN accepts an active course teacher or the institutional
   * ADMIN role, which reads every cohort of its organization without being
   * enrolled; tenant, cohort ownership and the effective capability are
   * still required.
   */
  public enum Membership { NONE, READ, WRITE, SELF, TEACHER_OR_ADMIN }

  /** @param scope verified organization and cohort
   * @param actor actual authenticated human */
  public record Access(CreditProvenancePort.Scope scope, CallerIdentity actor) { }
}
