package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.UUID;

public record CallerIdentity(
    String serviceId,
    UUID delegatedUserId,
    String requestId,
    String traceparent,
    boolean user) {
  /** Longitud máxima del identificador de traza en la base de datos. */
  private static final int MAX_TRACE_ID_LENGTH = 100;

  /**
   * Identidad de un servicio, con o sin docente delegado.
   *
   * @param serviceIdParam servicio llamador.
   * @param delegatedUserIdParam usuario delegado, si lo hay.
   * @param requestIdParam identificador de la petición.
   * @param traceparentParam contexto de traza W3C.
   */
  public CallerIdentity(
      String serviceIdParam,
      UUID delegatedUserIdParam,
      String requestIdParam,
      String traceparentParam) {
    this(serviceIdParam, delegatedUserIdParam, requestIdParam, traceparentParam, false);
  }

  /**
   * Identidad de un usuario que llega por el Gateway con su propia sesión.
   *
   * @param userId usuario autenticado.
   * @param requestId identificador de la petición.
   * @param traceparent contexto de traza W3C.
   * @return la identidad, marcada como de usuario.
   */
  public static CallerIdentity ofUser(UUID userId, String requestId, String traceparent) {
    return new CallerIdentity(userId.toString(), userId, requestId, traceparent, true);
  }

  /** @return identificador de traza para auditoría truncado a 100 caracteres */
  public String traceId() {
    String trace = (traceparent != null && !traceparent.isBlank()) ? traceparent : requestId;
    if (trace != null && trace.length() > MAX_TRACE_ID_LENGTH) {
      return trace.substring(0, MAX_TRACE_ID_LENGTH);
    }
    return trace;
  }
}
