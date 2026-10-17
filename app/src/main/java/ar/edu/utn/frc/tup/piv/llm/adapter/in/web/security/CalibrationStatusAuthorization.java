package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Lectura servicio a servicio del estado de calibración de un curso (issue #158):
 * Cursos consulta la calibración activa, las corridas y las asignaciones por desafío
 * antes de habilitar IA en una cohorte. Es una consulta de servicio: no hay docente
 * delegado ni membresía que verificar. El scope lo habilita el API Gateway. */
@Component
public class CalibrationStatusAuthorization {
  /** Identidad de servicio confiable esperada en {@code X-Service-Id}. */
  private final String trustedService;
  /** Scope requerido para consultar el estado de calibración. */
  private final String requiredScope;

  /** @param trustedServiceParam servicio confiable; vacío deshabilita esta lectura
   * @param requiredScopeParam scope requerido para la consulta */
  public CalibrationStatusAuthorization(
      @Value("${llm.calibration-status.trusted-service:}") String trustedServiceParam,
      @Value("${llm.calibration-status.required-scope:llm.calibration.read}")
          String requiredScopeParam) {
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
  }

  /** @return si quien llama es el servicio de Cursos configurado, sin lanzar excepciones */
  public boolean isCaller() {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    return trustedService != null && !trustedService.isBlank()
        && auth != null && trustedService.equals(auth.getName());
  }

  /** @return el servicio llamador, con su usuario delegado si lo informó
   * @throws org.springframework.web.server.ResponseStatusException 401 sin el
   *     scope; 403 si el usuario delegado viene y es inválido */
  public CallerIdentity require() {
    return GatewayIdentitySupport.requireServiceOnly(trustedService, requiredScope);
  }
}
