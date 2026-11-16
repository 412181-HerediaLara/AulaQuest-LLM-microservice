package ar.edu.utn.frc.tup.piv.llm.application.model;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Llamada lógica de calibración a persistir en {@code llm.ai_call_log} con
 * function_key {@code CALIBRATION}. Solo metadatos: nunca prompt, respuesta ni
 * secretos. Nunca cuenta para topes, presupuestos ni cuotas; sí para los
 * reportes de consumo.
 * @param occurredAt instante de finalización, en UTC
 * @param provider proveedor usado
 * @param model modelo usado
 * @param attribution dominio y curso; el usuario siempre es nulo en calibración
 * @param organizationId organización del contexto, o {@code null}
 * @param measure tokens, costo, latencia, resultado e intentos
 * @param trace identificadores de trazabilidad */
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
