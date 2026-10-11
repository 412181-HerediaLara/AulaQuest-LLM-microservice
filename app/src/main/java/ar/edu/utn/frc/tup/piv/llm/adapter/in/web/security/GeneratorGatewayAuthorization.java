package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Validación de identidad para el pedido de generación
 * ({@code /api/llm/v1/courses/{id}/generation-requests}). Acepta al docente
 * como usuario del Gateway y, sin cambios, la llamada M2M del servicio
 * confiable con su scope. Identidad ya resuelta por
 * {@code GatewayIdentityFilter}: ver {@link GatewayIdentitySupport}. */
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

  /** Resuelve la identidad del docente: como usuario del Gateway o, si no, como
   * servicio confiable con su scope y docente delegado.
   * @return la identidad del docente resuelta.
   * @throws org.springframework.web.server.ResponseStatusException 401/403
   *     según falte el permiso o la identidad delegada sea inválida */
  public CallerIdentity require() {
    CallerIdentity teacher = teacherUser();
    if (teacher != null) {
      return teacher;
    }
    return GatewayIdentitySupport.requireServiceAndScope(trustedService, requiredScope);
  }

  // Un usuario autenticado sin rol docente tiene sesión pero no permiso: 403.
  private CallerIdentity teacherUser() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth == null || trustedService.equals(auth.getName())) {
      return null;
    }
    UUID userId;
    try {
      userId = UUID.fromString(auth.getName());
    } catch (IllegalArgumentException exception) {
      return null;
    }
    if (!hasTeacherRole(auth)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "El usuario no es docente");
    }
    GatewayCallerDetails details = GatewayIdentitySupport.detailsOf(auth);
    return new CallerIdentity(auth.getName(), userId, details.requestId(), details.traceparent());
  }

  // Solo PROFESSOR opera el generador; TEACHER, DOCENTE y solo lectura no.
  private static boolean hasTeacherRole(Authentication auth) {
    return auth.getAuthorities().stream()
        .map(authority -> authority.getAuthority().trim().toUpperCase(java.util.Locale.ROOT))
        .anyMatch(role -> "PROFESSOR".equals(role) || "ROLE_PROFESSOR".equals(role));
  }
}
