package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Encuentra lo que creó una confirmación anterior con la misma clave: la
 * corrida de calibración guarda la clave de idempotencia por curso. */
public interface RubricConfirmationLookupPort {

  /** @param courseId curso
   * @param idempotencyKey clave de la confirmación
   * @return la corrida y los recursos que calibra, si ya existe */
  Optional<ConfirmedRun> findByIdempotencyKey(UUID courseId, UUID idempotencyKey);

  /** @param runId corrida de calibración
   * @param rubricVersionId rúbrica publicada
   * @param goldenSetVersionId golden set publicado
   * @param state estado de la corrida */
  record ConfirmedRun(UUID runId, UUID rubricVersionId, UUID goldenSetVersionId, String state) { }
}
