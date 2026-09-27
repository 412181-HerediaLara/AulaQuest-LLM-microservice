package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationAppeal;
import java.util.Optional;
import java.util.UUID;

/** Puerto de persistencia en el dominio para el ciclo de vida de apelaciones
 * (ADR-019). */
public interface ModerationAppealRepositoryPort {

  /** @param appeal apelación a persistir
   * @return la apelación persistida */
  ModerationAppeal save(ModerationAppeal appeal);

  /** @param id id de la apelación
   * @return la apelación, si existe */
  Optional<ModerationAppeal> findById(UUID id);

  /** @param incidentId id del incidente apelado
   * @return la apelación asociada al incidente, si existe */
  Optional<ModerationAppeal> findByIncidentId(UUID incidentId);

  /** @param incidentId id del incidente a verificar
   * @return {@code true} si ya existe una apelación para el incidente dado */
  boolean existsByIncidentId(UUID incidentId);
}
