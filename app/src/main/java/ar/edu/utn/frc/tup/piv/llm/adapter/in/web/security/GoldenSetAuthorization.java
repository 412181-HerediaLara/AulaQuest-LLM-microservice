package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Gateway identity validation shared by the course-scoped V2 evaluator.
 * Identidad ya resuelta por {@code GatewayIdentityFilter}: ver {@link
 * GatewayIdentitySupport}. */
@Component
public class GoldenSetAuthorization {
  /** Identidad de servicio confiable esperada en {@code X-Service-Id}. */
  private final String trustedService;

  /** Scope requerido para las operaciones estándar (curso/golden set). */
  private final String requiredScope;

  /** Scope requerido para gestionar plantillas institucionales de rúbrica. */
  private final String templateRequiredScope;

  /** Scope requerido para gestionar la calibración institucional. */
  private final String institutionalRequiredScope;

  /** @param trustedServiceParam identidad de servicio confiable esperada.
   * @param requiredScopeParam scope requerido para operaciones estándar.
   * @param templateRequiredScopeParam scope requerido para plantillas.
   * @param institutionalRequiredScopeParam scope de calibración. */
  @Autowired
  public GoldenSetAuthorization(
      @Value("${llm.gateway.trusted-service}") String trustedServiceParam,
      @Value("${llm.gateway.required-scope}") String requiredScopeParam,
      @Value("${llm.gateway.template-required-scope}") String templateRequiredScopeParam,
      @Value("${llm.gateway.institutional-required-scope}") String institutionalRequiredScopeParam) {
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
    this.templateRequiredScope = templateRequiredScopeParam;
    this.institutionalRequiredScope = institutionalRequiredScopeParam;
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
        "llm.institutional-calibration.manage");
  }

  /** Conveniencia para tests.
   * @param trustedServiceParam identidad de servicio confiable esperada.
   * @param requiredScopeParam scope requerido para operaciones estándar. */
  public GoldenSetAuthorization(String trustedServiceParam, String requiredScopeParam) {
    this(trustedServiceParam, requiredScopeParam, "llm:evaluator:template:manage");
  }

  /** Exige rol ADMIN y el scope de gestión institucional.
   * @return la identidad delegada resuelta.
   * @throws ResponseStatusException 403 si falta ADMIN o la identidad es
   *     inválida; 401 si falta el scope */
  public CallerIdentity requireInstitutionalManager() {
    return GatewayIdentitySupport.requireAdminAndScope(trustedService, institutionalRequiredScope);
  }

  /** Exige el scope estándar (curso/golden set) e identidad delegada.
   * @return la identidad delegada resuelta.
   * @throws ResponseStatusException 401 si falta el scope, 403 si la
   *     identidad delegada falta o es inválida */
  public CallerIdentity require() {
    return GatewayIdentitySupport.requireServiceAndScope(trustedService, requiredScope);
  }

  /** Platform templates affect every future course and therefore need their own
   * ADMIN scope.
   * @return la identidad delegada resuelta.
   * @throws ResponseStatusException 401 si falta el scope, 403 si la
   *     identidad delegada falta o es inválida */
  public CallerIdentity requireTemplateManager() {
    return GatewayIdentitySupport.requireServiceAndScope(trustedService, templateRequiredScope);
  }
}
