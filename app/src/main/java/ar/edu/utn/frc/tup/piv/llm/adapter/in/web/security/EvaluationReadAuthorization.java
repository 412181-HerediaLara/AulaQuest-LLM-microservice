package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Validación gateway→servicio para que un alumno consulte la nota de su
 * intento (US #4423). Mismo patrón que {@link TutorGatewayAuthorization}; el
 * scope lo tiene que habilitar el equipo del API Gateway. */
@Component
public class EvaluationReadAuthorization {
  /** Identidad de servicio confiable esperada en {@code X-Service-Id}. */
  private final String trustedService;
  /** Scope requerido para leer la nota de un intento. */
  private final String requiredScope;

  /** @param trustedServiceParam identidad de servicio confiable esperada
   * @param requiredScopeParam scope requerido para leer la nota */
  public EvaluationReadAuthorization(
      @Value("${llm.evaluation.read.trusted-service:practice-service}") String trustedServiceParam,
      @Value("${llm.evaluation.read.required-scope:llm.evaluation.read}") String requiredScopeParam) {
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
  }

  /** @return la identidad del llamador, con el alumno como delegado
   * @throws org.springframework.web.server.ResponseStatusException 401/403 */
  public CallerIdentity require() {
    return GatewayIdentitySupport.requireServiceAndScope(trustedService, requiredScope);
  }
}
