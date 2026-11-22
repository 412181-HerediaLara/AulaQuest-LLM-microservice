package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.baseguide.BaseGuideDtos.DiffResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.baseguide.BaseGuideDtos.HistoryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.baseguide.BaseGuideDtos.RevertRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.baseguide.BaseGuideDtos.SaveRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.baseguide.BaseGuideDtos.VersionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideAdminService.RevertCommand;
import ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideAdminService.SaveCommand;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Guía base del evaluador de la organización del request: la vigente, el
 * historial con diferencias, una versión nueva y la vuelta a una anterior. Solo
 * mapea; las reglas viven en {@link BaseGuideAdminService}. */
@RestController
@RequestMapping("${app.api.private-path}/evaluator-base-guide")
public class EvaluatorBaseGuideController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.model-assignment.manage";
  /** Permiso de lectura. */
  private static final String READ = "llm.catalog.read";
  /** Permiso de escritura. */
  private static final String WRITE = "llm.catalog.write";

  /** Casos de uso de la guía base. */
  private final BaseGuideAdminService service;
  /** Organización del request. */
  private final OrganizationScopeContext organizations;
  /** Identificador del servicio administrativo confiable. */
  private final String trustedService;
  /** Scope de autorización requerido. */
  private final String requiredScope;
  /** Servicios que pueden delegar el rol ADMIN. */
  private final Set<String> adminDelegatingServices;

  /** @param serviceParam casos de uso de la guía base
   * @param organizationsParam organización del request
   * @param trustedServiceParam servicio administrativo confiable
   * @param requiredScopeParam scope requerido
   * @param adminDelegatingServicesParam servicios que pueden delegar el rol ADMIN */
  public EvaluatorBaseGuideController(BaseGuideAdminService serviceParam, OrganizationScopeContext organizationsParam,
      @Value("${llm.gateway.trusted-service}") String trustedServiceParam,
      @Value("${llm.gateway.model-assignment-required-scope}") String requiredScopeParam,
      @Value("${llm.gateway.admin-delegating-services:}") String adminDelegatingServicesParam) {
    this.service = serviceParam;
    this.organizations = organizationsParam;
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
    this.adminDelegatingServices = GatewayIdentitySupport.parseServices(adminDelegatingServicesParam);
  }

  /**
   * @return la guía vigente de la organización (la de plataforma si no guardó
   *     ninguna)
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public VersionResponse current() {
    authorize();
    return VersionResponse.of(service.current(organizations.organizationFilter()));
  }

  /** @return el historial, de la versión más nueva a la más vieja */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/history")
  public HistoryResponse history() {
    authorize();
    return HistoryResponse.of(service.history(organizations.organizationFilter()));
  }

  /** @param version número de versión
   * @return esa versión, con su texto completo */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/versions/{version}")
  public VersionResponse version(@PathVariable int version) {
    authorize();
    return VersionResponse.of(service.version(organizations.organizationFilter(), version));
  }

  /** @param from versión base
   * @param to versión nueva
   * @return las diferencias entre ambas, línea por línea */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/diff")
  public DiffResponse diff(@RequestParam int from, @RequestParam int to) {
    authorize();
    return DiffResponse.of(service.diff(organizations.organizationFilter(), from, to));
  }

  /** @param body texto, motivo, versión leída y confirmación de piso
   * @return la versión nueva, ya vigente */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/versions")
  @ResponseStatus(HttpStatus.CREATED)
  public VersionResponse save(@RequestBody SaveRequest body) {
    UUID author = authorize().delegatedUserId();
    return VersionResponse.of(service.save(organizations.organizationForWrite(),
        new SaveCommand(body.text(), body.reason(), required(body.baseVersion(), "base_version"),
            Boolean.TRUE.equals(body.confirmFloorChange())), author));
  }

  /** @param body versión elegida, motivo, versión leída y confirmación de piso
   * @return la versión nueva, igual a la elegida y ya vigente */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/revert")
  @ResponseStatus(HttpStatus.CREATED)
  public VersionResponse revert(@RequestBody RevertRequest body) {
    UUID author = authorize().delegatedUserId();
    return VersionResponse.of(service.revert(organizations.organizationForWrite(),
        new RevertCommand(required(body.version(), "version"), body.reason(),
            required(body.baseVersion(), "base_version"), Boolean.TRUE.equals(body.confirmFloorChange())), author));
  }

  // Se valida después de autorizar: quien no puede administrar no se entera de
  // qué campos pide el cuerpo.
  private static int required(Integer value, String field) {
    if (value == null || value < 0) {
      throw new CodedException(CatalogCodes.LLM_BASE_GUIDE_INVALID, "El campo " + field + " es obligatorio",
          Map.of("field", field));
    }
    return value;
  }

  private CallerIdentity authorize() {
    if (HumanPrincipalSupport.isHumanCaller()) {
      return HumanPrincipalSupport.requireUser();
    }
    return GatewayIdentitySupport.requireAdminAndScope(trustedService, requiredScope, adminDelegatingServices);
  }
}
