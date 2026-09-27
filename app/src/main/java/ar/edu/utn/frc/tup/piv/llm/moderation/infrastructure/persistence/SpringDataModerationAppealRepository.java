package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Repositorio Spring Data JPA para la entidad de apelaciones de moderación. */
@Repository
public interface SpringDataModerationAppealRepository
    extends JpaRepository<ModerationAppealEntity, UUID> {

  /** @param incidentId id del incidente apelado
   * @return la entidad de apelación asociada al incidente, si existe */
  Optional<ModerationAppealEntity> findByIncidentId(UUID incidentId);

  /** @param incidentId id del incidente a verificar
   * @return {@code true} si ya existe una apelación para el incidente dado */
  boolean existsByIncidentId(UUID incidentId);

  /** Purga (a {@code NULL}) el motivo de las apelaciones asociadas a los
   * incidentes dados.
   * @param incidentIds ids de incidentes cuyas apelaciones purgar
   * @param now momento a registrar como última actualización
   * @return cantidad de apelaciones purgadas */
  @org.springframework.data.jpa.repository.Modifying
  @org.springframework.data.jpa.repository.Query(
      """
          UPDATE ModerationAppealEntity a
          SET a.appealReason = NULL, a.updatedAt = :now
          WHERE a.incidentId IN :incidentIds
      """)
  int purgeAppealsByIncidentIds(
      @org.springframework.data.repository.query.Param("incidentIds")
          java.util.Collection<UUID> incidentIds,
      @org.springframework.data.repository.query.Param("now") java.time.OffsetDateTime now);
}
