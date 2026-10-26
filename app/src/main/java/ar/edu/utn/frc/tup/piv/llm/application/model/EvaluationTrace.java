package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Correlación de la operación que produjo la evaluación.
 * @param requestId request identifier
 * @param traceparent W3C trace context */
public record EvaluationTrace(String requestId, String traceparent) { }
