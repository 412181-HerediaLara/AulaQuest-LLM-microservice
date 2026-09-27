package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.MultiValueMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Gateway identity validation shared by the course-scoped V2 evaluator. */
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

  /** Conveniencia para tests. El modo workbench que traía `dev` (identidad
   * simulada sin headers) se retiró en la integración de 2026-09-21: el
   * laboratorio ahora pasa por `gateway-mock`, que inyecta headers de identidad
   * reales, así que el servicio ya no tiene un bypass de autorización.
   * @param trustedServiceParam identidad de servicio confiable esperada.
   * @param requiredScopeParam scope requerido para operaciones estándar. */
  public GoldenSetAuthorization(String trustedServiceParam, String requiredScopeParam) {
    this(trustedServiceParam, requiredScopeParam, "llm:evaluator:template:manage");
  }

  /** Exige rol ADMIN y el scope de gestión institucional.
   * @param headers cabeceras HTTP de la petición en curso.
   * @return la identidad delegada resuelta.
   * @throws ResponseStatusException 403 si falta ADMIN o la identidad es
   *     inválida; 401 si falta el scope */
  public CallerIdentity requireInstitutionalManager(MultiValueMap<String, String> headers) {
    String roles = headers.getFirst("X-User-Roles");
    if (roles == null
        || Arrays.stream(roles.split(",")).map(String::trim).noneMatch("ADMIN"::equals)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Requiere rol ADMIN");
    }
    return requireScope(headers, institutionalRequiredScope);
  }

  /** Exige el scope estándar (curso/golden set) e identidad delegada.
   * @param headers cabeceras HTTP de la petición en curso.
   * @return la identidad delegada resuelta.
   * @throws ResponseStatusException 401 si falta el scope, 403 si la
   *     identidad delegada falta o es inválida */
  public CallerIdentity require(MultiValueMap<String, String> headers) {
    return requireScope(headers, requiredScope);
  }

  /** Platform templates affect every future course and therefore need their own
   * ADMIN scope.
   * @param headers cabeceras HTTP de la petición en curso.
   * @return la identidad delegada resuelta.
   * @throws ResponseStatusException 401 si falta el scope, 403 si la
   *     identidad delegada falta o es inválida */
  public CallerIdentity requireTemplateManager(MultiValueMap<String, String> headers) {
    return requireScope(headers, templateRequiredScope);
  }

  /** Valida servicio/scope y resuelve la identidad delegada de cabeceras.
   * @param headers cabeceras HTTP de la petición en curso.
   * @param scope scope requerido para la operación.
   * @return la identidad delegada resuelta.
   * @throws ResponseStatusException 401 si servicio/scope inválidos, 403
   *     si la identidad delegada falta o no es un UUID válido */
  private CallerIdentity requireScope(MultiValueMap<String, String> headers, String scope) {
    String serviceId = headers.getFirst("X-Service-Id");
    String scopes = headers.getFirst("X-Service-Scopes");
    String delegated = headers.getFirst("X-Delegated-User");
    if (!trustedService.equals(serviceId)
        || scopes == null
        || Arrays.stream(scopes.split("\\s+")).noneMatch(scope::equals)) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Falta el permiso requerido");
    }
    if (delegated == null) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Identidad delegada ausente");
    }
    try {
      return new CallerIdentity(
          serviceId,
          UUID.fromString(delegated),
          headers.getFirst("X-Request-Id"),
          headers.getFirst("traceparent"));
    } catch (IllegalArgumentException exception) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Identidad delegada inválida", exception);
    }
  }
}
