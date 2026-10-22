package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Autorización M2M del copiloto de autoría: servicio confiable, scope literal
 * y docente delegado. No reutiliza el rol docente porque el llamador es
 * Prácticos, que ya verificó la titularidad del desafío. */
@Component
public class AuthoringGatewayAuthorization {
  /** Llamador M2M obligatorio de este flujo. */
  private static final String PRACTICAL_SERVICE = "practical-challenge-service";
  /** Servicios confiables (separados por coma). */
  private final Set<String> trustedServices;
  /** Scope requerido. */
  private final String requiredScope;

  /**
   * @param trustedServicesParam servicios confiables, separados por coma
   * @param requiredScopeParam scope requerido
   */
  public AuthoringGatewayAuthorization(
      @Value("${llm.authoring.trusted-service:${llm.generator.trusted-service:practical-challenge-service}}")
          String trustedServicesParam,
      @Value("${llm.authoring.required-scope:${llm.generator.required-scope:llm.generator.manage}}")
          String requiredScopeParam) {
    this.trustedServices =
        new HashSet<>(
            Arrays.stream(trustedServicesParam.split(","))
                .map(String::strip)
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toSet()));
    this.trustedServices.add(PRACTICAL_SERVICE);
    this.requiredScope = requiredScopeParam;
  }

  /** @return la identidad delegada del docente
   * @throws org.springframework.web.server.ResponseStatusException 401/403 */
  public CallerIdentity require() {
    return GatewayIdentitySupport.requireServiceAndScope(trustedServices, requiredScope);
  }
}
