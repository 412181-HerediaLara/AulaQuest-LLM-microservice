package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Validación gateway→servicio para que un alumno apele su nota (US #4424).
 * Mismo patrón que {@link EvaluationReadAuthorization}; el scope lo
 * habilita el equipo del API Gateway. */
@Component
public class AppealAuthorization {
  /** Identidad de servicio confiable esperada en {@code X-Service-Id}. */
  private final String trustedService;
  /** Scope requerido para apelar una nota. */
  private final String requiredScope;

  /** @param trustedServiceParam identidad de servicio confiable esperada
   * @param requiredScopeParam scope requerido para apelar */
  public AppealAuthorization(
      @Value("${llm.evaluation.appeal.trusted-service:practice-service}") String trustedServiceParam,
      @Value("${llm.evaluation.appeal.required-scope:llm.evaluation.appeal}") String requiredScopeParam) {
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
  }

  /** @return la identidad del llamador, con el alumno como delegado
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403 */
  public CallerIdentity require() {
    return GatewayIdentitySupport.requireServiceAndScope(trustedService, requiredScope);
  }
}
