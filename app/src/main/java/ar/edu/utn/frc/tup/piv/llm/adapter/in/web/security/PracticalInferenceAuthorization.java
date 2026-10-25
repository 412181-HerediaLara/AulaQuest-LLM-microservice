package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.inference.PracticalInferenceEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Identidad de la inferencia ({@code /api/llm/v1/courses/{id}/inferences}):
 * solo el servicio de Desafíos Prácticos con {@code llm.inference.invoke}, sin
 * usuario delegado obligatorio. Identidad ya resuelta por
 * {@code GatewayIdentityFilter}: ver {@link GatewayIdentitySupport}. */
@Component
@PracticalInferenceEnabled
public class PracticalInferenceAuthorization {
  /** Identidad de servicio confiable esperada en {@code X-Service-Id}. */
  private final String trustedService;
  /** Scope requerido para pedir, consultar y cancelar inferencias. */
  private final String requiredScope;

  /** @param trustedServiceParam servicio confiable esperado
   * @param requiredScopeParam scope requerido */
  public PracticalInferenceAuthorization(
      @Value("${llm.inference.practical.trusted-service:practical-challenge-service}") String trustedServiceParam,
      @Value("${llm.inference.practical.required-scope:llm.inference.invoke}") String requiredScopeParam) {
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
  }

  /** @return el servicio llamador
   * @throws org.springframework.web.server.ResponseStatusException 401 sin
   *     identidad de servicio o sin el scope */
  public CallerIdentity require() {
    return GatewayIdentitySupport.requireServiceOnly(trustedService, requiredScope);
  }
}
