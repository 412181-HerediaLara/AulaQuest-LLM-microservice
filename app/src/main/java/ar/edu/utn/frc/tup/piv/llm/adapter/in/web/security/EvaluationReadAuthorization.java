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

  /** Alumno consultado en {@code learner_id}: el servicio actúa y el alumno es el
   * sujeto, como en tutor y chat RAG.
   * @param learnerId alumno consultado, puede ser {@code null}
   * @return identidad con el servicio como actor y el alumno como sujeto
   * @throws org.springframework.web.server.ResponseStatusException 401 sin permiso
   *     de servicio; 403 sin el scope; 400 si falta learner_id */
  public CallerIdentity requireLearner(java.util.UUID learnerId) {
    var auth = org.springframework.security.core.context.SecurityContextHolder.getContext()
        .getAuthentication();
    boolean workbench = GatewayIdentitySupport.isWorkbenchTrusted(auth);
    if (!workbench && (auth == null || !trustedService.equals(auth.getName()))) {
      throw new org.springframework.web.server.ResponseStatusException(
          org.springframework.http.HttpStatus.UNAUTHORIZED, "Falta el permiso requerido");
    }
    if (!workbench && !GatewayIdentitySupport.hasAuthority(auth, requiredScope)) {
      throw new org.springframework.web.server.ResponseStatusException(
          org.springframework.http.HttpStatus.FORBIDDEN, "Falta el scope requerido");
    }
    if (learnerId == null) {
      throw new org.springframework.web.server.ResponseStatusException(
          org.springframework.http.HttpStatus.BAD_REQUEST, "Falta el parámetro learner_id");
    }
    var details = GatewayIdentitySupport.detailsOf(auth);
    return new CallerIdentity(auth.getName(), learnerId, details.requestId(), details.traceparent());
  }
}
