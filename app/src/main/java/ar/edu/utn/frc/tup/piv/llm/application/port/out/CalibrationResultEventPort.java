package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/** Publica el resultado PAR-14 de una corrida de calibración en el outbox
 * transaccional, en la misma transacción que el cierre de la corrida (D-165).
 * Cada corrida emite exactamente un hecho: {@code CALIBRATION_APPROVED} si
 * cumple los umbrales o {@code CALIBRATION_OUT_OF_TOLERANCE} si no. */
public interface CalibrationResultEventPort {
  /** Tipo de evento cuando la corrida cumple PAR-14. */
  String APPROVED = "CALIBRATION_APPROVED";
  /** Tipo de evento cuando la corrida no cumple PAR-14. */
  String OUT_OF_TOLERANCE = "CALIBRATION_OUT_OF_TOLERANCE";

  /** Produce un ID de evento estable para el mismo hecho de resultado.
   * @param runId corrida que terminó
   * @param eventType tipo de evento de resultado
   * @return UUID determinista por corrida y tipo de evento */
  static UUID eventId(UUID runId, String eventType) {
    return UUID.nameUUIDFromBytes(
        ("llm.calibration-event.v1/" + eventType + "/" + runId).getBytes(StandardCharsets.UTF_8));
  }

  /** Registra el resultado de la corrida en el outbox.
   * @param event datos del resultado
   * @param correlation contexto de trazabilidad del hecho
   * @return {@code true} si se insertó una fila nueva */
  boolean publish(Result event, Correlation correlation);

  record Result(UUID eventId, UUID courseId, UUID calibrationRunId, boolean passed,
      BigDecimal deviationMetric, Map<String, BigDecimal> dimensionDeviations,
      OffsetDateTime occurredAt) { }

  /** @param requestId valor de X-Request-Id
   * @param traceparent traza W3C de la request */
  record Correlation(String requestId, String traceparent) { }
}
