package ar.edu.utn.frc.tup.piv.llm.application.model;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

// Llamada de calibración a persistir en {@code llm.ai_call_log} (function_key
// {@code CALIBRATION}). Solo metadatos; no cuenta para topes ni cuotas.
// @param occurredAt fin en UTC @param provider proveedor @param model modelo
// @param attribution dominio y curso; el usuario siempre es nulo
// @param organizationId organización del contexto, o {@code null}
// @param measure tokens, costo, latencia e intentos @param trace trazabilidad
public record CalibrationCallEntry(
    Instant occurredAt,
    String provider,
    String model,
    AiCallAttribution attribution,
    UUID organizationId,
    AiCallEntry.Measure measure,
    AiCallEntry.Trace trace) {

  /** Función de la fila; no es un {@code ModelFunction} y por eso no tiene tope
   * alguno. */
  public static final String FUNCTION_KEY = "CALIBRATION";

  /** Costo nunca nulo: la columna es NOT NULL.
   * @return costo de la medición, o cero si no hay */
  public BigDecimal costUsdOrZero() {
    return measure.costUsd() == null ? BigDecimal.ZERO : measure.costUsd();
  }
}
