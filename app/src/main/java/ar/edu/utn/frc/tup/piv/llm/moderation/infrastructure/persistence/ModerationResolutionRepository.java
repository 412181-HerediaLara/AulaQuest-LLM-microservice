package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationResolution;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationResolutionRepositoryPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** Adaptador de persistencia que implementa {@link
 * ModerationResolutionRepositoryPort} delegando en Spring Data JPA. */
@Repository
public class ModerationResolutionRepository implements ModerationResolutionRepositoryPort {

  /** Repositorio Spring Data JPA delegado. */
  private final SpringDataModerationResolutionRepository springDataRepository;

  /** @param springDataRepositoryParam repositorio Spring Data JPA delegado */
  public ModerationResolutionRepository(
      SpringDataModerationResolutionRepository springDataRepositoryParam) {
    this.springDataRepository = springDataRepositoryParam;
  }

  /** No pensado para extensión.
   * @param resolution resolución a persistir
   * @return la resolución persistida */
  @Override
  public ModerationResolution save(ModerationResolution resolution) {
    ModerationResolutionEntity entity = toEntity(resolution);
    ModerationResolutionEntity saved = springDataRepository.save(entity);
    return toDomain(saved);
  }

  /** No pensado para extensión.
   * @param incidentId id del incidente resuelto
   * @return la resolución asociada al incidente, si existe */
  @Override
  public Optional<ModerationResolution> findByIncidentId(UUID incidentId) {
    return springDataRepository.findByIncidentId(incidentId).map(this::toDomain);
  }

  /** No pensado para extensión.
   * @param incidentId id del incidente a verificar
   * @return {@code true} si ya existe una resolución para el incidente dado */
  @Override
  public boolean existsByIncidentId(UUID incidentId) {
    return springDataRepository.existsByIncidentId(incidentId);
  }

  private ModerationResolutionEntity toEntity(ModerationResolution domain) {
    return new ModerationResolutionEntity(
        domain.getId(),
        domain.getIncidentId(),
        domain.getResolvedBy(),
        domain.getResolution(),
        domain.getResolutionReason(),
        domain.getResolvedAt());
  }

  private ModerationResolution toDomain(ModerationResolutionEntity entity) {
    return new ModerationResolution(
        entity.getId(),
        entity.getIncidentId(),
        entity.getResolvedBy(),
        entity.getResolution(),
        entity.getResolutionReason(),
        entity.getResolvedAt());
  }
}
