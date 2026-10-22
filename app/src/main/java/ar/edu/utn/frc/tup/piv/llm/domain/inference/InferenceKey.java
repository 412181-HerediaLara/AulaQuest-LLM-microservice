package ar.edu.utn.frc.tup.piv.llm.domain.inference;

import java.util.UUID;

/** Identidad idempotente de una operación: servicio llamador, curso e id.
 * @param callerService servicio que la pidió
 * @param courseCohortId curso-cohorte
 * @param inferenceId id que elige el llamador (también Idempotency-Key) */
public record InferenceKey(String callerService, UUID courseCohortId, UUID inferenceId) {

  /** Exige las tres partes. */
  public InferenceKey {
    if (callerService == null || callerService.isBlank() || courseCohortId == null || inferenceId == null) {
      throw new IllegalArgumentException("caller service, course and inference id are required");
    }
  }
}
