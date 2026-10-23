package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Usuario que llama por el Gateway con su propia sesión (ADR-027 §7). */
public final class GatewayUserSupport {
  /** Rol de administrador, tal cual llega en {@code X-User-Roles}. */
  private static final String ADMIN_ROLE = "ADMIN";

  private GatewayUserSupport() { }

  /** El principal es el id (UUID) del usuario; workbench no cuenta.
   * @return el usuario del Gateway, o vacío si llama un servicio */
  public static Optional<CallerIdentity> gatewayUser() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth == null || GatewayIdentitySupport.isWorkbenchTrusted(auth)) {
      return Optional.empty();
    }
    UUID userId;
    try {
      userId = UUID.fromString(auth.getName());
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
    GatewayCallerDetails details = GatewayIdentitySupport.detailsOf(auth);
    return Optional.of(CallerIdentity.ofUser(userId, details.requestId(), details.traceparent()));
  }

  /** @return si el llamador tiene ADMIN (header crudo o authority) */
  public static boolean callerIsAdmin() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    return GatewayIdentitySupport.detailsOf(auth).userRoles().contains(ADMIN_ROLE)
        || GatewayIdentitySupport.hasAuthority(auth, "ROLE_" + ADMIN_ROLE);
  }

  /** "Mis keys" (HU 10110): solo un usuario con rol de docente en la plataforma
   * (PROFESSOR, GESTOR, TEACHER o DOCENTE) tiene keys propias. Un servicio no
   * puede tenerlas.
   * @return el docente que llama
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     401 sin usuario, 403 si no es docente */
  public static CallerIdentity requireHumanTeacherAccount() {
    CallerIdentity user = gatewayUser().orElseThrow(
        () -> LlmErrorCode.UNAUTHENTICATED.exception("Requiere un usuario"));
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    boolean teacher = GatewayIdentitySupport.detailsOf(auth).userRoles().stream()
        .anyMatch(role -> GatewayIdentitySupport.isTeacherRole(role) || "GESTOR".equalsIgnoreCase(role.trim()));
    if (!teacher) {
      throw LlmErrorCode.FORBIDDEN.exception("Requiere rol de docente");
    }
    return user;
  }

  /** Usuario: exige ADMIN. Servicio: aplica la regla que ya tenía.
   * @param serviceRule autorización vigente para servicios
   * @return el usuario ADMIN o la identidad que resuelva la regla
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     403 si el usuario no es ADMIN */
  public static CallerIdentity requireAdminUserOr(Supplier<CallerIdentity> serviceRule) {
    Optional<CallerIdentity> user = gatewayUser();
    if (user.isEmpty()) {
      return serviceRule.get();
    }
    if (!callerIsAdmin()) {
      throw LlmErrorCode.FORBIDDEN.exception("Requiere rol ADMIN");
    }
    return user.get();
  }
}
