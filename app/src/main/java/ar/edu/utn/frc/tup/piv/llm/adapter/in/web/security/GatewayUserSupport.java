package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Usuario que llama por el Gateway con su propia sesión (ADR-027 §7). */
public final class GatewayUserSupport {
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

  /**
   * The person calling with their own session. The role is not read here: the
   * route declares the
   * permission that admits the person.
   * @return the person; 401 when no person calls
   */
  public static CallerIdentity requireHumanAccount() {
    return gatewayUser().orElseThrow(
        () -> LlmErrorCode.UNAUTHENTICATED.exception("Requiere un usuario"));
  }
}
