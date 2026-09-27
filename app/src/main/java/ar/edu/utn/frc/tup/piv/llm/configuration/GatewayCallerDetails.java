package ar.edu.utn.frc.tup.piv.llm.configuration;

import java.util.Set;

/** Identidad delegada resuelta por {@link GatewayIdentityFilter}.
 * @param delegatedUser usuario delegado, sin parsear.
 * @param requestId id de correlación.
 * @param traceparent contexto de traza W3C.
 * @param teacherCourseIds cursos asignados al docente.
 * @param userRoles roles del usuario, sin prefijo. */
public record GatewayCallerDetails(
    String delegatedUser,
    String requestId,
    String traceparent,
    Set<String> teacherCourseIds,
    Set<String> userRoles) {

  /** Detalles vacíos, usados cuando no hay identidad delegada que resolver.
   * @return instancia sin usuario delegado, cursos ni roles */
  public static GatewayCallerDetails empty() {
    return new GatewayCallerDetails(null, null, null, Set.of(), Set.of());
  }
}
