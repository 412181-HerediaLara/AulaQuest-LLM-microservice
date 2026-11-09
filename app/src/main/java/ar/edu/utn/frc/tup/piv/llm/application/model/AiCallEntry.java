package ar.edu.utn.frc.tup.piv.llm.application.model;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Instant;

// Llamada de IA a persistir: solo metadatos, nunca pedido ni respuesta.
/** @param occurredAt instante de finalizacion, en UTC
 * @param call funcion, proveedor y modelo
 * @param attribution dominio, curso y usuario
 * @param courseAiEnabled si el curso usa IA; nulo si no hay curso
 * @param measure tokens, costo, latencia y resultado
 * @param trace identificadores de trazabilidad */
@SuppressWarnings("PMD.CommentSize")
public record AiCallEntry(
    Instant occurredAt,
    Call call,
    AiCallAttribution attribution,
    Boolean courseAiEnabled,
    Measure measure,
    Trace trace) {

  /** Identidad de la llamada.
   * @param function funcion de IA invocada
   * @param provider proveedor usado
   * @param model modelo usado
   * @param credentialId key usada (HU 10113, tarea 10139), o {@code null}
   * @param organizationId organizacion del contexto, o {@code null} */
  public record Call(ModelFunction function, String provider, String model, java.util.UUID credentialId,
      java.util.UUID organizationId) {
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
  /** @param inputTokens tokens de entrada
   * @param outputTokens tokens de salida
   * @param costUsd costo exacto en USD
   * @param latencyMs latencia observada
   * @param outcome resultado
   * @param attempts intentos
   * @param cachedTokens input tokens served from the provider's prompt cache, or {@code null} */
  public record Measure(
      int inputTokens,
      int outputTokens,
      BigDecimal costUsd,
      long latencyMs,
      String outcome,
      int attempts,
      Integer cachedTokens) {
    /** Measure of a call without cache information.
     * @param inputTokensParam tokens de entrada
     * @param outputTokensParam tokens de salida
     * @param costUsdParam costo exacto en USD
     * @param latencyMsParam latencia observada
     * @param outcomeParam resultado
     * @param attemptsParam intentos */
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
