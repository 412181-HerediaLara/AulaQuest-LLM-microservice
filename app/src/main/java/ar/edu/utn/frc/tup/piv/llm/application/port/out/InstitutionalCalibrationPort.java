package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Perfil y corridas de la calibración institucional. */
public interface InstitutionalCalibrationPort {
  /** @param key clave de idempotencia
   * @return la corrida institucional que dejó esa clave, si hay */
  Optional<StartedRun> findByKey(UUID key);

  /** @param key clave de idempotencia
   * @return la huella del pedido de esa clave; vacía si no hay o es previa */
  Optional<String> requestHash(UUID key);

  /** Encola la corrida; deploymentId null usa el modelo global. {@inheritDoc} */
  StartedRun start(UUID goldenSetVersionId, UUID rubricVersionId, UUID key, String requestHash, UUID actorId,
      UUID deploymentId);

  /** @return la plantilla del perfil institucional vigente, si hay */
  Optional<UUID> profileRubric();

  /** @return la plantilla de la última corrida institucional, si hay */
  Optional<UUID> latestRunRubric();

  /** @return la plantilla vigente, con el perfil bloqueado hasta el commit */
  Optional<UUID> lockProfileRubric();

  /** Falla si no hay candidato para calibrar o el elegido no lo es.
   * @param deploymentId modelo elegido, o {@code null}: el global */
  void requireCandidate(UUID deploymentId);

  /** Corrida institucional.
   * @param id corrida
   * @param rubricVersionId plantilla
   * @param goldenSetVersionId golden set
   * @param state estado */
  record StartedRun(UUID id, UUID rubricVersionId, UUID goldenSetVersionId, String state) { }
}
