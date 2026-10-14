package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.OffsetDateTime;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Publica los hechos de activación y suspensión de calibración en el outbox
 * transaccional, en la misma transacción que el cambio de estado (D-165).
 * El contrato AsyncAPI queda diferido al sync final. */
@SuppressWarnings("PMD.CommentSize") // Checkstyle requires a Javadoc tag for every event component.
public interface CalibrationActivationEventPort {
  /** Produce un ID de evento estable para el mismo hecho de activación.
   * @param activationId identidad durable de la activación
   * @param eventType tipo de evento de activación
   * @return UUID determinista por activación y tipo de evento */
  static UUID eventId(UUID activationId, String eventType) {
    return UUID.nameUUIDFromBytes(
        ("llm.calibration-event.v1/" + eventType + "/" + activationId)
            .getBytes(StandardCharsets.UTF_8));
  }

  /** Registra que una activación quedó vigente para el curso.
   * @param event datos mínimos de la activación
   * @param correlation contexto de trazabilidad de la request
   * @return {@code true} si se insertó una fila nueva en el outbox */
  boolean activated(Activation event, Correlation correlation);

  /** Registra que una activación dejó de ser apta para el curso.
   * @param event datos mínimos de la suspensión
   * @param correlation contexto de trazabilidad de la request
   * @return {@code true} si se insertó una fila nueva en el outbox */
  boolean suspended(Suspension event, Correlation correlation);

  /** Registra que una corrida de plataforma sin activación vigente requiere
   * recalibración (D-165). No pertenece a ningún curso y no suspende ninguna
   * activación.
   * @param event datos mínimos del hecho de recalibración
   * @param correlation contexto de trazabilidad de la request
   * @return {@code true} si se insertó una fila nueva en el outbox */
  boolean recalibrationRequired(RecalibrationRequired event, Correlation correlation);

  /** @param eventId identidad única del evento
   * @param activationId identidad durable de la activación
   * @param courseId curso propietario
   * @param scope alcance COURSE o PLATFORM
   * @param calibrationRunId corrida activada
   * @param challengeId desafío, si aplica
   * @param occurredAt instante del evento */
  record Activation(UUID eventId, UUID activationId, UUID courseId, String scope, UUID calibrationRunId,
      UUID challengeId, OffsetDateTime occurredAt) { }

  /** @param eventId identidad única del evento
   * @param activationId activación suspendida
   * @param courseId curso propietario
   * @param scope alcance COURSE o PLATFORM
   * @param challengeId desafío, si aplica
   * @param reasonCode motivo seguro
   * @param occurredAt instante del evento */
  record Suspension(UUID eventId, UUID activationId, UUID courseId, String scope, UUID challengeId,
      String reasonCode, OffsetDateTime occurredAt) { }

  /** @param calibrationRunId corrida de plataforma que dejó de ser apta
   * @param scope alcance del hecho: siempre {@code "PLATFORM"}
   * @param reasonCode código seguro del motivo de expiración
   * @param occurredAt instante del hecho */
  record RecalibrationRequired(UUID calibrationRunId, String scope, String reasonCode,
      OffsetDateTime occurredAt) { }

  /** Contexto de trazabilidad de la request que originó el hecho.
   * @param requestId valor de X-Request-Id
   * @param traceparent traza W3C de la request */
  record Correlation(String requestId, String traceparent) { }
}
