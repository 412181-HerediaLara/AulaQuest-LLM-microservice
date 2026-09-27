package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationResolution;
import java.util.Optional;
import java.util.UUID;

/** Puerto de persistencia en el dominio para el ciclo de vida y auditoría de
 * resoluciones (ADR-019). */
public interface ModerationResolutionRepositoryPort {

  /** @param resolution resolución a persistir
   * @return la resolución persistida */
  ModerationResolution save(ModerationResolution resolution);

  /** @param incidentId id del incidente resuelto
   * @return la resolución asociada al incidente, si existe */
  Optional<ModerationResolution> findByIncidentId(UUID incidentId);

  /** @param incidentId id del incidente a verificar
   * @return {@code true} si ya existe una resolución para el incidente dado */
  boolean existsByIncidentId(UUID incidentId);
}
