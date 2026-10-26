package ar.edu.utn.frc.tup.piv.llm.application.model;

/**
 * Valores de correlación de una petición que se propagan a la auditoría.
 *
 * @param requestId identificador de la petición ({@code X-Request-Id})
 * @param traceparent contexto de traza W3C
 */
public record RequestContext(String requestId, String traceparent) { }
