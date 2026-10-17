package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/** Publica el resultado de una corrida de calibración en el outbox
 * transaccional, en la misma transacción que el cierre de la corrida (D-165).
 * Una corrida que termina emite exactamente un hecho PAR-14:
 * {@code CALIBRATION_APPROVED} si cumple los umbrales o
 * {@code CALIBRATION_OUT_OF_TOLERANCE} si no. Una corrida que no pudo
 * ejecutarse emite {@code CALIBRATION_RUN_FAILED}. */
public interface CalibrationResultEventPort {
  /** Tipo de evento cuando la corrida cumple PAR-14. */
  String APPROVED = "CALIBRATION_APPROVED";
  /** Tipo de evento cuando la corrida no cumple PAR-14. */
  String OUT_OF_TOLERANCE = "CALIBRATION_OUT_OF_TOLERANCE";
  /** Tipo de evento cuando la corrida no pudo ejecutarse por una falla técnica. */
  String RUN_FAILED = "CALIBRATION_RUN_FAILED";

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

  /** Registra en el outbox que la corrida no pudo ejecutarse.
   * @param event datos de la falla
   * @param correlation contexto de trazabilidad del hecho
   * @return {@code true} si se insertó una fila nueva */
  boolean publishFailure(Failure event, Correlation correlation);

  record Result(UUID eventId, UUID courseId, UUID calibrationRunId, boolean passed,
      BigDecimal deviationMetric, Map<String, BigDecimal> dimensionDeviations,
      OffsetDateTime occurredAt) { }

  /** Falla técnica de una corrida; {@code reason} es el código estable del diagnóstico,
   * nunca el detalle del proveedor.
   * @param eventId id determinista del hecho
   * @param courseId curso-cohorte dueño de la corrida
   * @param runId corrida que falló
   * @param reason código de la falla ({@code PROVIDER_RATE_LIMIT}, ...)
   * @param failedAt momento de la falla */
  record Failure(UUID eventId, UUID courseId, UUID runId, String reason,
      OffsetDateTime failedAt) { }

  /** @param requestId valor de X-Request-Id
   * @param traceparent traza W3C de la request */
  record Correlation(String requestId, String traceparent) { }
}
