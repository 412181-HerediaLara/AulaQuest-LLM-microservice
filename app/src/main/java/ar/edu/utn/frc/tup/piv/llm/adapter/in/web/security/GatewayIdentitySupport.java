package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.Arrays;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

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

  /** Formato válido de un id de servicio delegante. */
  private static final Pattern SERVICE_ID = Pattern.compile("[a-z0-9][a-z0-9-]*");

  private GatewayIdentitySupport() { }

  /** Exige servicio/scope válidos y resuelve la identidad delegada.
   * @param trustedService identidad de servicio confiable esperada.
   * @param requiredScope scope requerido para la operación.
   * @return la identidad delegada resuelta.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     401/403 según falte el permiso o la identidad delegada sea inválida */
  public static CallerIdentity requireServiceAndScope(String trustedService, String requiredScope) {
    return callerIdentity(requireTrusted(trustedService, requiredScope));
  }

  /** Igual que la variante de un servicio, aceptando una lista explícita de
   * servicios confiables para el mismo scope.
   * @param trustedServices identidades de servicio confiables.
   * @param requiredScope scope requerido para la operación.
   * @return la identidad delegada resuelta.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     401/403 según falte el permiso o la identidad delegada sea inválida */
  public static CallerIdentity requireServiceAndScope(
      Set<String> trustedServices, String requiredScope) {
    return callerIdentity(requireTrusted(trustedServices, requiredScope));
  }

  /** Servicio a servicio: exige servicio y scope; el delegado es opcional.
   * @param trustedService identidad de servicio confiable esperada.
   * @param requiredScope scope requerido para la operación.
   * @return el llamador, con el usuario delegado si lo informó.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     401 sin permiso; 403 delegado inválido */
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
   * Falla con 401 sin permiso y 403 con un delegado inválido.
   * @param trustedService servicio confiable esperado.
   * @param requiredScope scope requerido.
   * @param learnerId alumno del cuerpo, puede ser {@code null}.
   * @return la identidad del alumno que interactúa. */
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
      throw LlmErrorCode.LLM_DELEGATED_IDENTITY_INVALID.exception(
          "Identidad delegada distinta de learnerId");

    }
    return identity;
  }

  private static Authentication requireTrusted(String trustedService, String requiredScope) {
    return requireTrusted(Set.of(trustedService), requiredScope);
  }

  private static Authentication requireTrusted(
      Set<String> trustedServices, String requiredScope) {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    boolean trusted =
        isWorkbenchTrusted(auth)
            || (auth != null
                && trustedServices.contains(auth.getName())
                && hasAuthority(auth, requiredScope));
    if (!trusted) {
      throw LlmErrorCode.UNAUTHENTICATED.exception("Falta el permiso requerido");
    }
    return auth;
  }

  /** Exige rol ADMIN además del servicio confiable y scope institucional.
   * Falla con 403/401 si falta el rol, el permiso o el delegado es inválido.
   * @param trustedService identidad de servicio confiable esperada.
   * @param requiredScope scope institucional requerido.
   * @return la identidad delegada resuelta. */
  public static CallerIdentity requireAdminAndScope(String trustedService, String requiredScope) {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (!isWorkbenchTrusted(auth) && !detailsOf(auth).userRoles().contains(ADMIN_ROLE)) {
      throw LlmErrorCode.FORBIDDEN.exception("Requiere rol ADMIN");
    }
    return requireServiceAndScope(trustedService, requiredScope);
  }

  /** Igual que la variante sin lista, aceptando servicios delegantes.
   * Falla con 403 sin ADMIN o delegación y 401 sin scope.
   * @param trustedService servicio confiable esperado.
   * @param requiredScope scope requerido.
   * @param delegatingServices servicios que delegan el rol ADMIN.
   * @return la identidad delegada resuelta. */
  public static CallerIdentity requireAdminAndScope(
      String trustedService, String requiredScope, Set<String> delegatingServices) {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    boolean delegating =
        !isWorkbenchTrusted(auth)
            && !detailsOf(auth).userRoles().contains(ADMIN_ROLE)
            && auth != null
            && delegatingServices.contains(auth.getName());
    if (!delegating) {
      return requireAdminAndScope(trustedService, requiredScope);
    }
    if (!hasAuthority(auth, requiredScope)) {
      throw LlmErrorCode.UNAUTHENTICATED.exception("Falta el permiso requerido");
    }
    return callerIdentity(auth);
  }

  /** Normaliza y valida una lista de ids de servicio separados por coma.
   * @param raw ids separados por coma, puede ser {@code null}.
   * @return conjunto inmutable de ids; vacío si no hay ninguno.
   * @throws IllegalArgumentException si algún id es inválido */
  public static Set<String> parseServices(String raw) {
    if (raw == null) {
      return Set.of();
    }
    Set<String> services =
        Arrays.stream(raw.split(","))
            .map(String::trim)
            .filter(value -> !value.isEmpty())
            .collect(Collectors.toUnmodifiableSet());
    for (String service : services) {
      if (!SERVICE_ID.matcher(service).matches()) {
        throw new IllegalArgumentException(
            "llm.gateway.admin-delegating-services: id de servicio inválido: " + service);
      }
    }
    return services;
  }

  private static CallerIdentity callerIdentity(Authentication auth) {
    GatewayCallerDetails details = detailsOf(auth);
    String delegated = details.delegatedUser();
    if (delegated == null || delegated.isBlank()) {
      throw LlmErrorCode.LLM_DELEGATED_IDENTITY_INVALID.exception("Identidad delegada ausente");
    }
    try {
      return new CallerIdentity(
          auth.getName(), UUID.fromString(delegated), details.requestId(), details.traceparent());
    } catch (IllegalArgumentException exception) {
      throw LlmErrorCode.LLM_DELEGATED_IDENTITY_INVALID.exception(
          "Identidad delegada inválida", exception);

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
