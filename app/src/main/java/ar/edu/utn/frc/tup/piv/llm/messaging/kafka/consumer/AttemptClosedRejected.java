package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;

/** Payload de {@code ATTEMPT_CLOSED_REJECTED}, sin transcript ni datos del alumno.
 * @param attemptId intento rechazado, o null si no se pudo leer
 * @param courseCohortId cohorte del intento, o null si no se pudo leer
 * @param originalEventId event_id del ATTEMPT_CLOSED, o null si no lo trae
 * @param reasonCode código estable del motivo ({@link AttemptClosedRejection})
 * @param reason texto legible y fijo del motivo */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record AttemptClosedRejected(
    UUID attemptId, UUID courseCohortId, UUID originalEventId, String reasonCode, String reason) {

  /** @param rejection motivo del rechazo
   * @param ids identificadores leídos del mensaje rechazado
   * @return el payload con el código y el texto fijo del motivo */
  static AttemptClosedRejected of(AttemptClosedRejection rejection, RejectedIds ids) {
    return new AttemptClosedRejected(
        ids.attemptId(),
        ids.courseCohortId(),
        ids.originalEventId(),
        rejection.name(),
        rejection.reason());
  }

  /** Identificadores que se pudieron leer del mensaje rechazado.
   * @param attemptId intento, o null
   * @param courseCohortId cohorte, o null
   * @param originalEventId event_id original, o null */
  record RejectedIds(UUID attemptId, UUID courseCohortId, UUID originalEventId) { }
}
