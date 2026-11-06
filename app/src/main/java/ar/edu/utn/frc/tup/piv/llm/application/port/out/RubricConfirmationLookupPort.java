package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Encuentra lo que creó una confirmación anterior con la misma clave: la
 * corrida de calibración guarda la clave de idempotencia por curso. */
public interface RubricConfirmationLookupPort {

  /** Serializa, hasta el fin de la transacción, las confirmaciones con esa clave.
   * @param courseId curso
   * @param idempotencyKey clave de la confirmación */
  void lockKey(UUID courseId, UUID idempotencyKey);

  /** Busca la corrida que dejó una confirmación anterior con esa clave.
   * @param courseId curso
   * @param idempotencyKey clave de la confirmación
   * @return la corrida y los recursos que calibra, si ya existe */
  Optional<ConfirmedRun> findByIdempotencyKey(UUID courseId, UUID idempotencyKey);

  /** @param runId corrida de calibración
   * @return el modelo con el que se lanzó la corrida, si existe */
  Optional<UUID> deploymentOf(UUID runId);

  /** @param runId corrida de calibración
   * @param rubricVersionId rúbrica publicada
   * @param goldenSetVersionId golden set publicado
   * @param state estado de la corrida
   * @param fromConfirmation si la creó una confirmación y no otra corrida
   * @param goldenSetOnly si la confirmación solo cargó casos nuevos para un pack */
  record ConfirmedRun(UUID runId, UUID rubricVersionId, UUID goldenSetVersionId, String state,
      boolean fromConfirmation, boolean goldenSetOnly) { }
}
