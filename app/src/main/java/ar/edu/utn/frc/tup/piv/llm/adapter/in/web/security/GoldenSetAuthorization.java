package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Gateway identity validation shared by the course-scoped V2 evaluator.
 * Identidad ya resuelta por {@code GatewayIdentityFilter}: ver {@link
 * GatewayIdentitySupport}. */
@Component
public class GoldenSetAuthorization {
  /**
   * Identidad de servicio confiable esperada en {@code X-Service-Id}.
   */
  private final String trustedService;

  /**
   * Scope requerido para las operaciones estándar (curso/golden set).
   */
  private final String requiredScope;

  /**
   * Scope requerido para gestionar plantillas institucionales de rúbrica.
   */
  private final String templateRequiredScope;

  /**
   * Scope requerido para gestionar la calibración institucional.
   */
  private final String institutionalRequiredScope;

  /**
   * Servicios que pueden delegar el rol ADMIN.
   */
  private final Set<String> adminDelegatingServices;
  /** Completes person permissions on course routes reached through service delegation. */
  private final DelegatedCoursePermission delegatedPermissions;

  /** @param trustedServiceParam identidad de servicio confiable esperada.
   * @param requiredScopeParam scope requerido para operaciones estándar.
   * @param templateRequiredScopeParam scope requerido para plantillas.
   * @param institutionalRequiredScopeParam scope de calibración.
   * @param adminDelegatingServicesParam servicios que delegan ADMIN (coma).
   * @throws IllegalArgumentException si algún id de servicio es inválido */
  public GoldenSetAuthorization(
      String trustedServiceParam, String requiredScopeParam, String templateRequiredScopeParam,
      String institutionalRequiredScopeParam, String adminDelegatingServicesParam) {
    this(trustedServiceParam, requiredScopeParam, templateRequiredScopeParam, institutionalRequiredScopeParam,
        adminDelegatingServicesParam, null);
  }

  /** @param trustedServiceParam trusted service
   * @param requiredScopeParam standard service scope
   * @param templateRequiredScopeParam template scope
   * @param institutionalRequiredScopeParam institutional scope
   * @param adminDelegatingServicesParam admin delegating services
   * @param delegatedPermissionsParam delegated course-person permission evaluator */
  @Autowired
  public GoldenSetAuthorization(
      @Value("${llm.gateway.trusted-service}") String trustedServiceParam,
      @Value("${llm.gateway.required-scope}") String requiredScopeParam,
      @Value("${llm.gateway.template-required-scope}") String templateRequiredScopeParam,
      @Value("${llm.gateway.institutional-required-scope}") String institutionalRequiredScopeParam,
      @Value("${llm.gateway.admin-delegating-services:}") String adminDelegatingServicesParam,
      DelegatedCoursePermission delegatedPermissionsParam) {
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
    this.templateRequiredScope = templateRequiredScopeParam;
    this.institutionalRequiredScope = institutionalRequiredScopeParam;
    this.adminDelegatingServices = GatewayIdentitySupport.parseServices(adminDelegatingServicesParam);
    this.delegatedPermissions = delegatedPermissionsParam;
  }

  /** Construye con el scope institucional por defecto.
   * @param trustedServiceParam identidad de servicio confiable esperada.
   * @param requiredScopeParam scope requerido para operaciones estándar.
   * @param templateRequiredScopeParam scope requerido para plantillas. */
  public GoldenSetAuthorization(
      String trustedServiceParam, String requiredScopeParam, String templateRequiredScopeParam) {
    this(
        trustedServiceParam,
        requiredScopeParam,
        templateRequiredScopeParam,
        "llm.institutional-calibration.manage",
        "");
  }

  /** Conveniencia para tests.
   * @param trustedServiceParam identidad de servicio confiable esperada.
   * @param requiredScopeParam scope requerido para operaciones estándar. */
  public GoldenSetAuthorization(String trustedServiceParam, String requiredScopeParam) {
    this(trustedServiceParam, requiredScopeParam, "llm:evaluator:template:manage");
  }

  /** Sin servicio de confianza: solo sirve para las guardas humanas, que leen el
   * contexto de seguridad y no usan scopes de servicio. */
  public GoldenSetAuthorization() {
    this("", "", "", "", "");
  }

  /**
   * Exige ADMIN (o servicio delegante) y el scope institucional. según falte
   * ADMIN, el scope o la identidad sea inválida
   * @return la identidad delegada resuelta.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 403/401
   */
  public CallerIdentity requireInstitutionalManager() {
    return GatewayIdentitySupport.requireAdminAndScope(
        trustedService, institutionalRequiredScope, adminDelegatingServices);
  }

  /**
   * Configuración global de IA editable solo por ADMIN (RF-IA-24): mismo
   * servicio y scope estándar que {@link #require()}, más el rol ADMIN. según
   * falte ADMIN, el scope o la identidad sea inválida
   * @return la identidad delegada resuelta.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 403/401
   */
  public CallerIdentity requireAdmin() {
    return GatewayIdentitySupport.requireAdminAndScope(trustedService, requiredScope);
  }

  /** Exige un usuario ADMIN del Gateway, como antes de los códigos de permiso.
   * @return el actor humano administrador.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403 */
  public CallerIdentity requireHumanAdmin() {
    CallerIdentity actor = HumanPrincipalSupport.requireUser();
    var auth = org.springframework.security.core.context.SecurityContextHolder
        .getContext().getAuthentication();
    if (!GatewayIdentitySupport.detailsOf(auth).userRoles().contains("ADMIN")) {
      throw LlmErrorCode.FORBIDDEN.exception("Rol requerido ausente");
    }
    return actor;
  }

  /**
   * Read access to the global AI admin routes: a human caller was already
   * authorized by the read-or-write permission check, so any gateway user
   * passes; services keep the standard trusted-service and scope rule.
   * @return the human actor or the delegated service identity.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403
   */
  public CallerIdentity requireAdminReader() {
    return isHumanCaller() ? HumanPrincipalSupport.requireUser() : require();
  }

  /**
   * Exige el scope estándar (curso/golden set) e identidad delegada. según
   * falte el scope o la identidad delegada sea inválida
   * @return la identidad delegada resuelta.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403
   */
  public CallerIdentity require() {
    CallerIdentity actor = GatewayIdentitySupport.requireServiceAndScope(trustedService, requiredScope);
    if (delegatedPermissions != null && isCourseRequest()) {
      delegatedPermissions.require(actor);
    }
    return actor;
  }

  private static boolean isCourseRequest() {
    if (!(org.springframework.web.context.request.RequestContextHolder.getRequestAttributes()
        instanceof org.springframework.web.context.request.ServletRequestAttributes attributes)) {
      return false;
    }
    var request = attributes.getRequest();
    return request.getRequestURI().contains("/courses/") || request.getParameter("course_cohort_id") != null;
  }

  /**
   * Platform templates affect every future course and therefore need their own
   * ADMIN scope. según falte el scope o la identidad delegada sea inválida
   * @return la identidad delegada resuelta.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403
   */
  public CallerIdentity requireTemplateManager() {
    return GatewayIdentitySupport.requireServiceAndScope(trustedService, templateRequiredScope);
  }

  /**
   * Reads of the global rubric templates: a person is decided by the permission
   * code alone, services keep the template-manager scope rule.
   * @return the human actor or the delegated template-manager service identity.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403
   */
  public CallerIdentity requirePermittedUserOrTemplateManager() {
    return isHumanCaller() ? HumanPrincipalSupport.requireUser() : requireTemplateManager();
  }

  /**
   * Read access to the institutional calibration: a human caller was already
   * authorized by {@code llm.calibrations.read}, which the PROFESSOR and GESTOR
   * packs also hold, so any gateway user passes; services keep the ADMIN and
   * institutional scope rule.
   * @return the human actor or the delegated service identity.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403
   */
  public CallerIdentity requireInstitutionalReader() {
    return isHumanCaller() ? HumanPrincipalSupport.requireUser() : requireInstitutionalManager();
  }

  /**
   * Resolves a human administrator or a service enabled for the institutional
   * scope: the human path keeps the ADMIN role develop required.
   * @return the human administrator or the delegated institutional service.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403
   */
  public CallerIdentity requireHumanAdminOrInstitutionalManager() {
    if (!isHumanCaller()) {
      return requireInstitutionalManager();
    }
    CallerIdentity actor = HumanPrincipalSupport.requireUser();
    var auth = org.springframework.security.core.context.SecurityContextHolder
        .getContext().getAuthentication();
    var legacyRoles = GatewayIdentitySupport.detailsOf(auth).userRoles();
    if (!legacyRoles.isEmpty() && !legacyRoles.contains("ADMIN")) {
      throw LlmErrorCode.FORBIDDEN.exception("Rol requerido ausente");
    }
    return actor;
  }

  /**
   * Write access to the institutional golden set: a human caller was already
   * authorized by {@code llm.golden-set.write} and carries no legacy ADMIN role
   * when the session comes from a permission pack, so any gateway user passes;
   * services keep the ADMIN and institutional scope rule.
   * @return the human actor or the delegated service identity.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403
   */
  public CallerIdentity requireInstitutionalWriter() {
    return requireInstitutionalReader();
  }

  /**
   * Routes whose human access is decided by their permission code alone: any
   * gateway user passes (course membership, when it applies, is still checked
   * by the caller); services keep the standard trusted-service and scope rule.
   * @return the human actor or the delegated service identity.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403
   */
  public CallerIdentity requirePermittedUserOrService() {
    return isHumanCaller() ? HumanPrincipalSupport.requireUser() : require();
  }

  /** Human callers of a route guarded by a permission code alone: any gateway
   * user passes (course membership, when it applies, is still checked by the
   * caller); services are rejected as they were by the legacy teacher guard.
   * @return the human actor.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401 */
  public CallerIdentity requirePermittedUser() {
    return HumanPrincipalSupport.requireUser();
  }

  /** Account-level routes decided by their permission code alone (no course
   * scope): any gateway user passes; services are rejected.
   * @return the human actor.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401 */
  public CallerIdentity requirePermittedAccount() {
    return HumanPrincipalSupport.requireUser();
  }

  /**
   * Same as {@link #requirePermittedAccount()} but services keep the standard
   * trusted-service and scope rule.
   * @return the human actor or the delegated service identity.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403
   */
  public CallerIdentity requirePermittedAccountOrService() {
    return isHumanCaller() ? HumanPrincipalSupport.requireUser() : require();
  }

  /**
   * the consumption permission code, so any gateway user passes; services keep
   * the ADMIN and standard scope rule of {@link
   * #requirePermittedConsumptionActor()}.
   * @return the human actor or the delegated service identity.
   */
  public CallerIdentity requirePermittedConsumptionActor() {
    if (isHumanCaller()) {
      return HumanPrincipalSupport.requireUser();
    }
    return GatewayIdentitySupport.requireAdminAndScope(trustedService, requiredScope);
  }

  /**
   * the code alone, services keep the ADMIN and standard scope rule.
   * @return the human actor or the delegated service identity.
   */
  public CallerIdentity requirePermittedAdminOrService() {
    return isHumanCaller() ? HumanPrincipalSupport.requireUser() : requireAdmin();
  }

  /**
   * alone, services keep the standard scope rule.
   * @return the human actor or the delegated service identity.
   */
  public CallerIdentity requirePermittedModelAdmin() {
    return isHumanCaller() ? HumanPrincipalSupport.requireUser() : require();
  }

  /**
   * code alone, services keep the institutional scope rule.
   * @return the human actor or the delegated service identity.
   */
  public CallerIdentity requirePermittedUserOrInstitutionalManager() {
    return isHumanCaller() ? HumanPrincipalSupport.requireUser() : requireInstitutionalManager();
  }

  /** Indica si quien llama es un usuario humano (principal {@code user}), sin
   * lanzar excepciones: permite que un endpoint atienda al docente humano con
   * su regla y conserve la de servicio para el resto.
   * @return {@code true} si el contexto tiene un usuario del Gateway cuyo id
   *     coincide con el nombre del principal. */
  public boolean isHumanCaller() {
    var auth = org.springframework.security.core.context.SecurityContextHolder
        .getContext().getAuthentication();
    if (auth == null) {
      return false;
    }
    String userId = GatewayIdentitySupport.detailsOf(auth).authenticatedUser();
    return userId != null && !userId.isBlank() && userId.equals(auth.getName());
  }
}
