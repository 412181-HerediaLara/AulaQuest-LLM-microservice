package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Repositorio Spring Data JPA para la entidad de resoluciones. */
@Repository
public interface SpringDataModerationResolutionRepository
    extends JpaRepository<ModerationResolutionEntity, UUID> {

  /** @param incidentId id del incidente resuelto
   * @return la entidad de resolución asociada al incidente, si existe */
  Optional<ModerationResolutionEntity> findByIncidentId(UUID incidentId);

  /** @param incidentId id del incidente a verificar
   * @return {@code true} si ya existe una resolución para el incidente dado */
  boolean existsByIncidentId(UUID incidentId);

  /** Purga (a {@code NULL}) el motivo de las resoluciones asociadas a los
   * incidentes dados.
   * @param incidentIds ids de incidentes cuyas resoluciones purgar
   * @return cantidad de resoluciones purgadas */
  @org.springframework.data.jpa.repository.Modifying
  @org.springframework.data.jpa.repository.Query(
      """
          UPDATE ModerationResolutionEntity r
          SET r.resolutionReason = NULL
          WHERE r.incidentId IN :incidentIds
      """)
  int purgeResolutionsByIncidentIds(
      @org.springframework.data.repository.query.Param("incidentIds")
          java.util.Collection<UUID> incidentIds);
}
