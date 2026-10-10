package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

/** Único punto donde las clases de autorización M2M leen la identidad ya
 * resuelta por {@code GatewayIdentityFilter} vía {@link SecurityContextHolder},
 * nunca releyendo headers HTTP crudos (eso reintroduce el bug de
 * case-sensitivity de {@code MultiValueMap.getFirst} contra los nombres en
 * minúscula que expone el servlet container). */
public final class GatewayIdentitySupport {
  /** Marca la identidad resuelta por el bypass local de workbench (ver {@code
   * GatewayIdentityFilter}). */
  private static final String ROLE_WORKBENCH = "ROLE_WORKBENCH";
  /** Rol exigido (crudo, tal cual llega en {@code X-User-Roles}) para
   * operaciones institucionales (plantillas/calibración a nivel plataforma). */
  private static final String ADMIN_ROLE = "ADMIN";

  private GatewayIdentitySupport() { }

  /** Exige servicio/scope válidos y resuelve la identidad delegada.
   * @param trustedService identidad de servicio confiable esperada.
   * @param requiredScope scope requerido para la operación.
   * @return la identidad delegada resuelta.
   * @throws ResponseStatusException 401/403 según falte el permiso o la
   *     identidad delegada sea inválida */
  public static CallerIdentity requireServiceAndScope(String trustedService, String requiredScope) {
    return callerIdentity(requireTrusted(trustedService, requiredScope));
  }

  /** Consulta de servicio a servicio: exige servicio y scope, y el usuario
   * delegado es opcional (queda {@code null} si no viene).
   * @param trustedService identidad de servicio confiable esperada.
   * @param requiredScope scope requerido para la operación.
   * @return el llamador, con el usuario delegado si lo informó.
   * @throws ResponseStatusException 401 sin permiso; 403 delegado inválido */
  public static CallerIdentity requireServiceOnly(String trustedService, String requiredScope) {
    Authentication auth = requireTrusted(trustedService, requiredScope);
    GatewayCallerDetails details = detailsOf(auth);
    String delegated = details.delegatedUser();
    if (delegated == null || delegated.isBlank()) {
      return new CallerIdentity(auth.getName(), null, details.requestId(), details.traceparent());
    }
    return callerIdentity(auth);
  }

  /** Tutor: sin delegado (o en workbench) el alumno es {@code learnerId}.
   * @param trustedService servicio confiable esperado.
   * @param requiredScope scope requerido.
   * @param learnerId alumno del cuerpo, puede ser {@code null}.
   * @return la identidad del alumno que interactúa.
   * @throws ResponseStatusException 401 sin permiso; 403 delegado inválido */
  public static CallerIdentity requireServiceAndScopeForLearner(
      String trustedService, String requiredScope, UUID learnerId) {
    Authentication auth = requireTrusted(trustedService, requiredScope);
    GatewayCallerDetails details = detailsOf(auth);
    if (isWorkbenchTrusted(auth)) {
      return learnerId == null
          ? callerIdentity(auth)
          : new CallerIdentity(auth.getName(), learnerId, details.requestId(), details.traceparent());
    }
    String delegated = details.delegatedUser();
    if (delegated == null || delegated.isBlank()) {
      return new CallerIdentity(
          auth.getName(), learnerId, details.requestId(), details.traceparent());
    }
    CallerIdentity identity = callerIdentity(auth);
    if (learnerId != null && !learnerId.equals(identity.delegatedUserId())) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "Identidad delegada distinta de learnerId");
    }
    return identity;
  }

  private static Authentication requireTrusted(String trustedService, String requiredScope) {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    boolean trusted =
        isWorkbenchTrusted(auth)
            || (auth != null && trustedService.equals(auth.getName()) && hasAuthority(auth, requiredScope));
    if (!trusted) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Falta el permiso requerido");
    }
    return auth;
  }

  /** Exige rol ADMIN además del servicio confiable y scope institucional.
   * @param trustedService identidad de servicio confiable esperada.
   * @param requiredScope scope institucional requerido.
   * @return la identidad delegada resuelta.
   * @throws ResponseStatusException 403/401 según falte el rol, el permiso o
   *     la identidad delegada sea inválida */
  public static CallerIdentity requireAdminAndScope(String trustedService, String requiredScope) {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (!isWorkbenchTrusted(auth) && !detailsOf(auth).userRoles().contains(ADMIN_ROLE)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Requiere rol ADMIN");
    }
    return requireServiceAndScope(trustedService, requiredScope);
  }

  private static CallerIdentity callerIdentity(Authentication auth) {
    GatewayCallerDetails details = detailsOf(auth);
    String delegated = details.delegatedUser();
    if (delegated == null || delegated.isBlank()) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Identidad delegada ausente");
    }
    try {
      return new CallerIdentity(
          auth.getName(), UUID.fromString(delegated), details.requestId(), details.traceparent());
    } catch (IllegalArgumentException exception) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "Identidad delegada inválida", exception);
    }
  }

  /** @param auth autenticación en curso, puede ser {@code null}
   * @return si la autenticación viene del bypass local de workbench */
  public static boolean isWorkbenchTrusted(Authentication auth) {
    return hasAuthority(auth, ROLE_WORKBENCH);
  }

  /** @param auth autenticación en curso, puede ser {@code null}
   * @param authority nombre exacto de la authority buscada
   * @return si la autenticación tiene esa authority concedida */
  public static boolean hasAuthority(Authentication auth, String authority) {
    return auth != null
        && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals(authority));
  }

  /** @param auth autenticación en curso, puede ser {@code null}
   * @return los detalles resueltos por el filtro, vacíos si no hay ninguno */
  public static GatewayCallerDetails detailsOf(Authentication auth) {
    if (auth != null && auth.getDetails() instanceof GatewayCallerDetails details) {
      return details;
    }
    return GatewayCallerDetails.empty();
  }

  /** Determina si un rol corresponde a un docente/profesor.
   * @param role nombre del rol recibido
   * @return true si es docente */
  public static boolean isTeacherRole(String role) {
    if (role == null) {
      return false;
    }
    String normalized = role.toUpperCase(java.util.Locale.ROOT).trim();
    return "TEACHER".equals(normalized)
        || "DOCENTE".equals(normalized)
        || "PROFESSOR".equals(normalized)
        || "ROLE_TEACHER".equals(normalized)
        || "ROLE_DOCENTE".equals(normalized)
        || "ROLE_PROFESSOR".equals(normalized);
  }
}
