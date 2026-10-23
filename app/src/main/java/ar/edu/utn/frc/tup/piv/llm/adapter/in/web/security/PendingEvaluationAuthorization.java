package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Validación gateway→servicio del conteo de pendientes de un curso (US
 * #4996). Es una consulta de servicio: el usuario delegado es opcional. El
 * scope lo tiene que habilitar el equipo del API Gateway. */
@Component
public class PendingEvaluationAuthorization {
  /** Identidad de servicio confiable esperada en {@code X-Service-Id}. */
  private final String trustedService;
  /** Scope requerido para consultar el conteo. */
  private final String requiredScope;

  /** @param trustedServiceParam servicio confiable; vacío rechaza toda llamada
   * @param requiredScopeParam scope requerido para consultar el conteo */
  public PendingEvaluationAuthorization(
      @Value("${llm.evaluation.pending.trusted-service:}") String trustedServiceParam,
      @Value("${llm.evaluation.pending.required-scope:llm.evaluation.pending.read}")
          String requiredScopeParam) {
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
  }

  /** @return el servicio llamador, con su usuario delegado si lo informó
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     401 sin permiso o sin servicio configurado; 403 si el usuario
   *     delegado viene y es inválido */
  public CallerIdentity require() {
    if (HumanPrincipalSupport.isHumanCaller()) {
      // Person access is gated by the llm.evaluation.read permission on the endpoint.
      return HumanPrincipalSupport.requireUser();
    }
    if (trustedService == null || trustedService.isBlank()) {
      // Sin consumidor acordado todavía: nadie puede consultar, tampoco el bypass local.
      throw LlmErrorCode.UNAUTHENTICATED.exception("Falta el permiso requerido");
    }
    return GatewayIdentitySupport.requireServiceOnly(trustedService, requiredScope);
  }
}
