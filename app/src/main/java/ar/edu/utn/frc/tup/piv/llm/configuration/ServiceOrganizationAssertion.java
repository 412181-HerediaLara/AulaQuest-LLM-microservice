package ar.edu.utn.frc.tup.piv.llm.configuration;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.UUID;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Organización de un principal de servicio: una sola regla, compartida por
 * OrganizationScopeContext y los parámetros de créditos. Sale únicamente del
 * header {@code X-Organization-Id}, que el Gateway escribe desde el claim
 * firmado del token; el query {@code organization_id} nunca la aporta, solo se
 * compara con ella en {@link OrganizationReceivingFilter}. */
public final class ServiceOrganizationAssertion {
  /** Tipo de principal del Gateway para un servicio. */
  private static final String SERVICE_PRINCIPAL = "service";

  private ServiceOrganizationAssertion() { }

  /** @param request request en curso
   * @return la organización del header; vacío para una persona,
   *     o si el header falta o es inválido */
  public static Optional<UUID> of(HttpServletRequest request) {
    String value = request.getHeader(IdentityHeaders.ORGANIZATION_ID);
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

  /** @return la organización del request en curso,
   *     o vacío fuera de un request */
  public static Optional<UUID> current() {
    return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
        ? of(attributes.getRequest())
        : Optional.empty();
  }
}
