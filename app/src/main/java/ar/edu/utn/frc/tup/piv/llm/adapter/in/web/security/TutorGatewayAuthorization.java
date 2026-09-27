package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.MultiValueMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Validación de identidad gateway→servicio para el tutor (`POST
 * /api/llm/tutor/interactions`). Mismo patrón que {@link
 * GoldenSetAuthorization} (M2M: servicio + scope + usuario delegado) pero con
 * su propia property — el tutor no comparte el scope de administración del
 * golden set. No se edita `GoldenSetAuthorization` para no tocar código de otro
 * dueño ([[no-tocar-codigo-ajeno]]). */
@Component
public class TutorGatewayAuthorization {
  /** Identidad de servicio confiable esperada en {@code X-Service-Id}. */
  private final String trustedService;

  /** Scope requerido para operar sobre el tutor. */
  private final String requiredScope;

  /** @param trustedServiceParam identidad de servicio confiable esperada.
   * @param requiredScopeParam scope requerido para operar sobre el tutor. */
  public TutorGatewayAuthorization(
      @Value("${llm.tutor.trusted-service}") String trustedServiceParam,
      @Value("${llm.tutor.required-scope}") String requiredScopeParam) {
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
  }

  /** Valida servicio/scope y resuelve la identidad delegada de cabeceras.
   * @param headers cabeceras HTTP de la petición en curso.
   * @return la identidad delegada resuelta.
   * @throws ResponseStatusException 401 si servicio/scope inválidos, 403
   *     si la identidad delegada falta o no es un UUID válido */
  public CallerIdentity require(MultiValueMap<String, String> headers) {
    String serviceId = headers.getFirst("X-Service-Id");
    String scopes = headers.getFirst("X-Service-Scopes");
    String delegated = headers.getFirst("X-Delegated-User");
    if (!trustedService.equals(serviceId)
        || scopes == null
        || Arrays.stream(scopes.split("\\s+")).noneMatch(requiredScope::equals)) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Falta el permiso requerido");
    }
    if (delegated == null) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Identidad delegada ausente");
    }
    try {
      return new CallerIdentity(
          serviceId,
          UUID.fromString(delegated),
          headers.getFirst("X-Request-Id"),
          headers.getFirst("traceparent"));
    } catch (IllegalArgumentException exception) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Identidad delegada inválida", exception);
    }
  }
}
