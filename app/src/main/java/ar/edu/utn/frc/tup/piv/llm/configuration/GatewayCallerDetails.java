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

  /** Constructor del contrato del Gateway, que no trae cursos del docente.
   * @param authenticatedUser usuario autenticado de {@code X-User-Id}
   * @param requestIdParam id de correlación
   * @param traceparentParam contexto de traza W3C
   * @param roles roles del usuario, sin prefijo */
  public GatewayCallerDetails(
      String authenticatedUser, String requestIdParam, String traceparentParam, Set<String> roles) {
    this(authenticatedUser, requestIdParam, traceparentParam, Set.of(), roles);
  }

  /** Usuario autenticado de {@code X-User-Id}: nombre del contrato del Gateway
   * para el mismo dato que {@link #delegatedUser()}.
   * @return id del usuario autenticado, sin parsear */
  public String authenticatedUser() {
    return delegatedUser;
  }
}
