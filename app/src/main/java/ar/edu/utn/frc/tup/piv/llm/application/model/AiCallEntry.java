package ar.edu.utn.frc.tup.piv.llm.application.model;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.RoutingReason;
import java.math.BigDecimal;
import java.time.Instant;

// Llamada de IA a persistir: solo metadatos, nunca pedido ni respuesta.
/** @param occurredAt instante de finalizacion, en UTC
 * @param call funcion, proveedor y modelo
 * @param attribution dominio, curso y usuario
 * @param courseAiEnabled si el curso usa IA; nulo si no hay curso
 * @param measure tokens, costo, latencia y resultado
 * @param trace identificadores de trazabilidad */
public record AiCallEntry(
    Instant occurredAt,
    Call call,
    AiCallAttribution attribution,
    Boolean courseAiEnabled,
    Measure measure,
    Trace trace) {

  // Identidad de la llamada: funcion, proveedor, modelo, key usada
  // (HU 10113), organizacion del contexto, alcance de la key
  // (credentialScope) y por donde salio segun la politica
  // (routingReason). Los opcionales pueden ser {@code null}.
  public record Call(ModelFunction function, String provider, String model, java.util.UUID credentialId,
      java.util.UUID organizationId, String credentialScope, RoutingReason routingReason) {
    /** Compatible constructor without a scope snapshot.
     * @param functionParam funcion de IA invocada
     * @param providerParam proveedor usado
     * @param modelParam modelo usado
     * @param credentialIdParam key usada, o {@code null}
     * @param organizationIdParam organizacion del contexto, o {@code null} */
    public Call(ModelFunction functionParam, String providerParam, String modelParam,
        java.util.UUID credentialIdParam, java.util.UUID organizationIdParam) {
      this(functionParam, providerParam, modelParam, credentialIdParam, organizationIdParam, null, null);
    }
    /** Sin organizacion en el contexto.
     * @param functionParam funcion de IA invocada
     * @param providerParam proveedor usado
     * @param modelParam modelo usado
     * @param credentialIdParam key usada, o {@code null} */
    public Call(ModelFunction functionParam, String providerParam, String modelParam,
        java.util.UUID credentialIdParam) {
      this(functionParam, providerParam, modelParam, credentialIdParam, null);
    }

    /** Sin key conocida.
     * @param functionParam funcion de IA invocada
     * @param providerParam proveedor usado
     * @param modelParam modelo usado */
    public Call(ModelFunction functionParam, String providerParam, String modelParam) {
      this(functionParam, providerParam, modelParam, null);
    }
  }

  // Medicion de la llamada.
  // Tokens de entrada y de salida, costo exacto en USD, latencia observada,
  // resultado, intentos y tokens de entrada servidos por la caché de prompts
  // del proveedor (null si no lo informa).
  public record Measure(
      int inputTokens,
      int outputTokens,
      BigDecimal costUsd,
      long latencyMs,
      String outcome,
      int attempts,
      Integer cachedTokens) {
    /** Measure of a call without cache information. */
    public Measure(int inputTokensParam, int outputTokensParam, BigDecimal costUsdParam, long latencyMsParam,
        String outcomeParam, int attemptsParam) {
      this(inputTokensParam, outputTokensParam, costUsdParam, latencyMsParam, outcomeParam, attemptsParam, null);
    }
  }

  /** Trazabilidad de la solicitud que origino la llamada.
   * @param requestId valor de {@code X-Request-Id}, o {@code null}
   * @param traceparent valor de {@code traceparent}, o {@code null} */
  public record Trace(String requestId, String traceparent) {
    /** Sin trazabilidad disponible. */
    public static final Trace NONE = new Trace(null, null);
  }
}
