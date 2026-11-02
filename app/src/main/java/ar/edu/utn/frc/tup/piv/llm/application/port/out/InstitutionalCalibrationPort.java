package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Perfil y corridas de la calibración institucional. */
public interface InstitutionalCalibrationPort {
  /** @param key clave de idempotencia
   * @return la corrida institucional que dejó esa clave, si hay */
  Optional<StartedRun> findByKey(UUID key);

  /** @param goldenSetVersionId golden set institucional publicado
   * @param rubricVersionId plantilla institucional publicada
   * @param actorId admin */
  void configureProfile(UUID goldenSetVersionId, UUID rubricVersionId, UUID actorId);

  /** @param goldenSetVersionId golden set institucional publicado
   * @param rubricVersionId plantilla institucional publicada
   * @param key clave de idempotencia
   * @param actorId admin
   * @return la corrida encolada con el modelo candidato elegido */
  StartedRun start(UUID goldenSetVersionId, UUID rubricVersionId, UUID key, UUID actorId);

  /** @return la plantilla del perfil institucional vigente, si hay */
  Optional<UUID> profileRubric();

  /** @return la plantilla vigente, con el perfil bloqueado hasta el commit */
  Optional<UUID> lockProfileRubric();

  /** Falla si no hay un modelo candidato elegido para calibrar. */
  void requireCandidate();

  /** Corrida institucional.
   * @param id corrida
   * @param rubricVersionId plantilla
   * @param goldenSetVersionId golden set
   * @param state estado */
  record StartedRun(UUID id, UUID rubricVersionId, UUID goldenSetVersionId, String state) { }
}
