package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

/** Guards de flujos HUMANOS (docente/admin): principal {@code user}, sin servicio.
 * El UUID de {@code X-User-Id} es el actor. Identidad resuelta por el filtro.
 */
public final class HumanPrincipalSupport {

  private HumanPrincipalSupport() { }

  /** Indica si quien llama es un usuario humano, sin lanzar excepciones.
   * @return {@code true} si el principal es un usuario del Gateway. */
  public static boolean isHumanCaller() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth == null) {
      return false;
    }
    String userId = GatewayIdentitySupport.detailsOf(auth).authenticatedUser();
    return userId != null && !userId.isBlank() && userId.equals(auth.getName());
  }

  /** Exige principal {@code user} con alguno de los roles dados.
   * @param allowedRoles roles aceptados, sin prefijo
   * @return actor humano resuelto. */
  public static CallerIdentity requireUserWithRole(String... allowedRoles) {
    CallerIdentity actor = requireUser();
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    Set<String> roles = GatewayIdentitySupport.detailsOf(auth).userRoles();
    for (String allowed : allowedRoles) {
      if (roles.contains(allowed)) {
        return actor;
      }
    }
    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Rol requerido ausente");
  }

  /** Exige principal {@code user}; el rol y la membresía los decide el dominio.
   * @return actor humano resuelto. */
  public static CallerIdentity requireUser() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth == null) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Falta el permiso requerido");
    }
    GatewayCallerDetails details = GatewayIdentitySupport.detailsOf(auth);
    UUID actor = humanActor(auth, details);
    return new CallerIdentity(auth.getName(), actor, details.requestId(), details.traceparent());
  }

  private static UUID humanActor(Authentication auth, GatewayCallerDetails details) {
    String userId = details.authenticatedUser();
    if (userId == null || userId.isBlank() || !userId.equals(auth.getName())) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Identidad delegada ausente");
    }
    try {
      return UUID.fromString(userId);
    } catch (IllegalArgumentException exception) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "Identidad delegada inválida", exception);
    }
  }

}
