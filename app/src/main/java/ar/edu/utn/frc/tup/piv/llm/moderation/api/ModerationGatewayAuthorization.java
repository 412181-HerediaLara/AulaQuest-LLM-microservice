package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProblemDetailsFactory;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Validador de identidad y alcance M2M para endpoints de moderación (POST
 * /moderation/v1/decisions). Exige JWT o cabeceras de Gateway con el scope
 * requerido ('llm.moderation.decide'). */
@Component
public class ModerationGatewayAuthorization {

  /** Nombre del servicio de confianza autorizado a invocar el endpoint M2M. */
  private final String trustedService;
  /** Scope requerido para invocar el endpoint de decisiones de moderación. */
  private final String requiredScope;
  /** Si el modo workbench está habilitado: omite toda validación de scope (solo
   * dev/tests). */
  private final boolean workbench;

  /** @param trustedServiceParam nombre del servicio de confianza autorizado
   * @param requiredScopeParam scope requerido para invocar el endpoint
   * @param workbenchParam si el modo workbench está habilitado */
  public ModerationGatewayAuthorization(
      @Value("${llm.moderation.trusted-service:chat-service}") String trustedServiceParam,
      @Value("${llm.moderation.required-scope:llm.moderation.decide}") String requiredScopeParam,
      @Value("${llm.workbench.enabled:false}") boolean workbenchParam) {
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
    this.workbench = workbenchParam;
  }

  /** Valida que la petición cuente con la autenticación requerida y el scope
   * 'llm.moderation.decide'. Si no cumple los requisitos, lanza
   * ResponseStatusException con 401 UNAUTHORIZED según CA5. */
  public void requireScope() {
    if (workbench) {
      return;
    }

    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    boolean hasAuthority =
        auth != null
            && auth.isAuthenticated()
            && auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(a -> requiredScope.equals(a) || ("ROLE_" + requiredScope).equals(a));
    if (!hasAuthority) {
      throw LlmErrorCode.UNAUTHENTICATED.exception(
          "Missing scope: " + requiredScope, Map.of("scope", requiredScope));
    }
  }
}
