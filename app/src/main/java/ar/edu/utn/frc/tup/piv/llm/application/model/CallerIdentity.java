package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.UUID;

public record CallerIdentity(
    String serviceId, UUID delegatedUserId, String requestId, String traceparent) {
  /** Longitud máxima del identificador de traza en la base de datos. */
  private static final int MAX_TRACE_ID_LENGTH = 100;

  /** @return identificador de traza para auditoría truncado a 100 caracteres */
  public String traceId() {
    String trace = (traceparent != null && !traceparent.isBlank()) ? traceparent : requestId;
    if (trace != null && trace.length() > MAX_TRACE_ID_LENGTH) {
      return trace.substring(0, MAX_TRACE_ID_LENGTH);
    }
    return trace;
  }
}
