package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Perfil y corridas de la calibración institucional. */
public interface InstitutionalCalibrationPort {
  /** @param key clave de idempotencia
   * @return la corrida institucional que dejó esa clave, si hay */
  Optional<StartedRun> findByKey(UUID key);

  /** @param key clave de idempotencia
   * @return la huella del pedido que creó la corrida con esa clave;
   *     vacía si no hay corrida o es anterior a la huella */
  Optional<String> requestHash(UUID key);

  /** @param goldenSetVersionId golden set institucional publicado
   * @param rubricVersionId plantilla institucional publicada
   * @param key clave de idempotencia
   * @param requestHash huella del pedido (clave reusada con otro contenido)
   * @param actorId admin
   * @param deploymentId modelo candidato elegido, o {@code null} para el objetivo global
   * @return la corrida encolada con el modelo candidato elegido */
  StartedRun start(UUID goldenSetVersionId, UUID rubricVersionId, UUID key, String requestHash, UUID actorId,
      UUID deploymentId);

  /** @return la plantilla del perfil institucional vigente, si hay */
  Optional<UUID> profileRubric();

  /** @return la plantilla de la última corrida institucional, aprobada o no, si hay */
  Optional<UUID> latestRunRubric();

  /** @return la plantilla vigente, con el perfil bloqueado hasta el commit */
  Optional<UUID> lockProfileRubric();

  /** Falla si no hay un modelo candidato para calibrar o si el elegido no lo es.
   * @param deploymentId modelo elegido en el pedido, o {@code null} para el objetivo global */
  void requireCandidate(UUID deploymentId);

  /** Corrida institucional.
   * @param id corrida
   * @param rubricVersionId plantilla
   * @param goldenSetVersionId golden set
   * @param state estado */
  record StartedRun(UUID id, UUID rubricVersionId, UUID goldenSetVersionId, String state) { }
}
