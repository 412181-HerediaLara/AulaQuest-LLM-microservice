package ar.edu.utn.frc.tup.piv.llm.configuration;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.UUID;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Organización que un principal de servicio afirma con {@code organization_id}:
 * una sola regla, compartida por OrganizationScopeContext y los parámetros de
 * créditos, que nunca la leen por su cuenta. */
public final class ServiceOrganizationAssertion {
  /** Tipo de principal del Gateway para un servicio. */
  private static final String SERVICE_PRINCIPAL = "service";

  private ServiceOrganizationAssertion() { }

  /** @param request request en curso
   * @return la organización afirmada; vacío para una persona,
   *     o si el valor falta o es inválido */
  public static Optional<UUID> of(HttpServletRequest request) {
    String value = request.getParameter(OrganizationScopeContext.ORGANIZATION_PARAM);
    if (!SERVICE_PRINCIPAL.equals(request.getHeader(IdentityHeaders.PRINCIPAL_TYPE))
        || value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(UUID.fromString(value.trim()));
    } catch (IllegalArgumentException malformed) {
      return Optional.empty();
    }
  }

  /** @return la organización afirmada en el request en curso,
   *     o vacío fuera de un request */
  public static Optional<UUID> current() {
    return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
        ? of(attributes.getRequest())
        : Optional.empty();
  }
}
