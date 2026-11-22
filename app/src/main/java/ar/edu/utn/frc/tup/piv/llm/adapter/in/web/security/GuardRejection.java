package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;

/** Status of a rejected guard. 401 means only "no authenticated identity":
 * the web app takes it as an expired session and logs the person out, so an
 * identified caller that lacks a service, scope or permission gets 403. */
final class GuardRejection {

  private GuardRejection() { }

  /** @param auth current authentication, may be {@code null}
   * @return 401 {@code UNAUTHENTICATED} without an authenticated caller,
   *     403 {@code FORBIDDEN} otherwise */
  static CodedException missingPermission(Authentication auth) {
    if (auth == null || auth instanceof AnonymousAuthenticationToken || !auth.isAuthenticated()) {
      return LlmErrorCode.UNAUTHENTICATED.exception("No autenticado");
    }
    return LlmErrorCode.FORBIDDEN.exception("Falta el permiso requerido");
  }
}
