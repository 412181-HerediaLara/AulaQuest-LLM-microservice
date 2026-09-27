package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.MultiValueMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Validación de identidad gateway→servicio para RAG (`/api/llm/rag/**`). Mismo
 * patrón M2M que {@link TutorGatewayAuthorization}/{@link
 * GoldenSetAuthorization}, pero con su propia property: RAG es una épica
 * distinta (EP-09) del tutor (EP-05) — un scope propio evita acoplar permisos
 * de una funcionalidad a la otra (decisión tomada al planificar el port de
 * `demoLLMSpringAi`). No se edita `TutorGatewayAuthorization` para no tocar. */
@Component
public class RagGatewayAuthorization {
  /** Identidad de servicio confiable esperada en {@code X-Service-Id}. */
  private final String trustedService;

  /** Scope requerido para operar sobre {@code /api/llm/rag/**}. */
  private final String requiredScope;

  /** Si está habilitado, permite peticiones locales sin identidad M2M (solo
   * desarrollo). */
  private final boolean workbench;

  /** Usuario simulado usado cuando el modo workbench está habilitado. */
  private final UUID workbenchUser;

  /** @param trustedServiceParam identidad de servicio confiable esperada.
   * @param requiredScopeParam scope requerido para operar sobre RAG.
   * @param workbenchParam si el modo workbench (sin identidad M2M) está
   * @param workbenchUserParam usuario simulado del modo workbench. */
  public RagGatewayAuthorization(
      @Value("${llm.rag.trusted-service}") String trustedServiceParam,
      @Value("${llm.rag.required-scope}") String requiredScopeParam,
      @Value("${llm.workbench.enabled:false}") boolean workbenchParam,
      @Value("${llm.workbench.user-id:11111111-1111-1111-1111-111111111111}") UUID workbenchUserParam) {
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
    this.workbench = workbenchParam;
    this.workbenchUser = workbenchUserParam;
  }

  /** Resuelve la identidad para operar sobre RAG: modo workbench si está
   * habilitado sin M2M, o validación estándar de servicio/scope/delegada.
   * @param headers cabeceras HTTP de la petición en curso.
   * @return la identidad resuelta (workbench o delegada).
   * @throws ResponseStatusException 401 si servicio/scope inválidos, 403
   *     si la identidad delegada falta o no es un UUID válido */
  public CallerIdentity require(MultiValueMap<String, String> headers) {
    String serviceId = headers.getFirst("X-Service-Id");
    // Defensa en profundidad: el modo workbench solo se confia para peticiones
    // locales que NO traen identidad M2M del gateway. Si la peticion si trae
    // `X-Service-Id`, se valida como cualquier otra: un workbench habilitado
    // por error no abre /rag/** a un servicio sin el scope requerido.
    if (workbench && serviceId == null) {
      return new CallerIdentity(
          "workbench",
          workbenchUser,
          headers.getFirst("X-Request-Id"),
          headers.getFirst("traceparent"));
    }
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
