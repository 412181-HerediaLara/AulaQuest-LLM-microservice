package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Validación de identidad gateway→servicio para RAG (`/api/llm/rag/**`). Mismo
 * patrón M2M que {@link TutorGatewayAuthorization}/{@link
 * GoldenSetAuthorization}, con su propio scope (RAG es una épica distinta,
 * EP-09, del tutor EP-05). El bypass de workbench se marca en {@code
 * GatewayIdentityFilter} y lo respeta {@link GatewayIdentitySupport}. */
@Component
public class RagGatewayAuthorization {
  /** Identidad de servicio confiable esperada en {@code X-Service-Id}. */
  private final String trustedService;

  /** Scope requerido para operar sobre {@code /api/llm/rag/**}. */
  private final String requiredScope;

  /** @param trustedServiceParam identidad de servicio confiable esperada.
   * @param requiredScopeParam scope requerido para operar sobre RAG. */
  public RagGatewayAuthorization(
      @Value("${llm.rag.trusted-service}") String trustedServiceParam,
      @Value("${llm.rag.required-scope}") String requiredScopeParam) {
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
  }

  /** Resuelve la identidad para operar sobre RAG (workbench o M2M delegada).
   * @return la identidad resuelta.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403
   *     según falte el permiso o la identidad delegada sea inválida */
  public CallerIdentity require() {
    return GatewayIdentitySupport.requireServiceAndScope(trustedService, requiredScope);
  }

  /** Flujo humano RAG: usuario con rol docente o ADMIN, sin servicio.
   * @return actor humano resuelto. */
  public CallerIdentity requireHuman() {
    return HumanPrincipalSupport.requireUserWithRole(
        "GESTOR", "PROFESSOR", "PROFESSOR_READ_ONLY", "TEACHER", "DOCENTE", "ADMIN");
  }

  /** Gestión de material RAG: docente con su sesión o servicio con scope (el chat
   * sigue solo M2M). Workbench no trae roles: sigue por {@link #require()}.
   * @return actor humano docente o identidad delegada por el servicio.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403 */
  public CallerIdentity requireMaterialManager() {
    boolean workbench = GatewayIdentitySupport.isWorkbenchTrusted(
        SecurityContextHolder.getContext().getAuthentication());
    return HumanPrincipalSupport.isHumanCaller() && !workbench ? requireHuman() : require();
  }

  /** RAG material writes: a human caller was already authorized by the
   * {@code llm.rag.write} permission code, so any gateway user passes; the
   * workbench and services keep the standard trusted-service and scope rule.
   * @return the human actor or the delegated service identity.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403 */
  public CallerIdentity requirePermittedMaterialManager() {
    boolean workbench = GatewayIdentitySupport.isWorkbenchTrusted(
        SecurityContextHolder.getContext().getAuthentication());
    return HumanPrincipalSupport.isHumanCaller() && !workbench
        ? HumanPrincipalSupport.requireUser() : require();
  }

  /** Chat RAG del alumno (clase C): servicio confiable con el alumno del cuerpo
   * como sujeto. Sin identidad delegada ni alumno no hay sujeto.
   * @param learnerId alumno del cuerpo, puede ser {@code null}.
   * @return servicio como actor y el alumno como sujeto.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403 */
  public CallerIdentity requireLearner(java.util.UUID learnerId) {
    CallerIdentity identity = require();
    // El chat estudiantil no deriva identidad del body ni del bypass workbench.
    if (!trustedService.equals(identity.serviceId()) || learnerId == null
        || !learnerId.equals(identity.delegatedUserId())) {
      throw LlmErrorCode.LLM_DELEGATED_IDENTITY_INVALID.exception(
          "Identidad delegada distinta de learnerId");
    }
    return identity;
  }
}
