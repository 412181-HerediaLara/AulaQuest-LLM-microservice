package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Validación de identidad gateway→servicio para el pedido de generación
 * ({@code /api/llm/v1/courses/{id}/generation-requests}). Mismo patrón M2M
 * que {@link GoldenSetAuthorization}, con su propio scope. Identidad ya
 * resuelta por {@code GatewayIdentityFilter}: ver {@link GatewayIdentitySupport}. */
@Component
@GenerationJobsEnabled
public class GeneratorGatewayAuthorization {
  /** Identidad de servicio confiable esperada en {@code X-Service-Id}. */
  private final String trustedService;

  /** Scope requerido para pedir y consultar generaciones. */
  private final String requiredScope;

  /** @param trustedServiceParam identidad de servicio confiable esperada.
   * @param requiredScopeParam scope requerido para operar sobre generaciones. */
  public GeneratorGatewayAuthorization(
      @Value("${llm.generator.trusted-service}") String trustedServiceParam,
      @Value("${llm.generator.required-scope}") String requiredScopeParam) {
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
  }

  /** Valida servicio/scope y resuelve la identidad delegada del docente.
   * @return la identidad delegada resuelta.
   * @throws org.springframework.web.server.ResponseStatusException 401/403
   *     según falte el permiso o la identidad delegada sea inválida */
  public CallerIdentity require() {
    return GatewayIdentitySupport.requireServiceAndScope(trustedService, requiredScope);
  }
}
