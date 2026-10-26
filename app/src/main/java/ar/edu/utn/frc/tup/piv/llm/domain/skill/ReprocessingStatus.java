package ar.edu.utn.frc.tup.piv.llm.domain.skill;

/** Estados del ciclo de vida de una subcorrida durable de reproceso (D-132).
 * La subcorrida nace {@code PENDING}, pasa a {@code RUNNING} al despacharse y
 * termina en {@code COMPLETED} o {@code FAILED}. Un replay con la misma clave de
 * idempotencia nunca reabre una subcorrida terminada. */
public enum ReprocessingStatus {
  /** Subcorrida registrada, todavía no despachada. */
  PENDING,
  /** Espera el transcript que debe reenviar el servicio de origen. */
  AWAITING_ORIGIN_RESEND,
  /** Subcorrida en ejecución por el evaluador. */
  RUNNING,
  /** Subcorrida despachada y cerrada sin error. */
  COMPLETED,
  /** Subcorrida rechazada o fallida; conserva el motivo ciego. */
  FAILED
}
