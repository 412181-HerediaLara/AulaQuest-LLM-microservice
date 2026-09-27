package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import org.springframework.beans.factory.annotation.Value;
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
   * @throws org.springframework.web.server.ResponseStatusException 401/403
   *     según falte el permiso o la identidad delegada sea inválida */
  public CallerIdentity require() {
    return GatewayIdentitySupport.requireServiceAndScope(trustedService, requiredScope);
  }
}
