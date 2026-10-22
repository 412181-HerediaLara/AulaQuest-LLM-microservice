package ar.edu.utn.frc.tup.piv.llm.domain.inference;

/** Correlación guardada con la operación para que el worker pueda propagar
 * {@code X-Request-Id} y {@code traceparent} al proveedor.
 * @param requestId valor de {@code X-Request-Id}, o {@code null}
 * @param traceparent valor de {@code traceparent}, o {@code null} */
public record InferenceCorrelation(String requestId, String traceparent) { }
