package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationAppeal;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationAppealRepositoryPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** Adaptador de persistencia que implementa {@link
 * ModerationAppealRepositoryPort} delegando en Spring Data JPA. */
@Repository
public class ModerationAppealRepository implements ModerationAppealRepositoryPort {

  /** Repositorio Spring Data JPA delegado. */
  private final SpringDataModerationAppealRepository springDataRepository;

  /** @param springDataRepositoryParam repositorio Spring Data JPA delegado */
  public ModerationAppealRepository(SpringDataModerationAppealRepository springDataRepositoryParam) {
    this.springDataRepository = springDataRepositoryParam;
  }

  /** No pensado para extensión.
   * @param appeal apelación a persistir
   * @return la apelación persistida */
  @Override
  public ModerationAppeal save(ModerationAppeal appeal) {
    ModerationAppealEntity entity = toEntity(appeal);
    ModerationAppealEntity saved = springDataRepository.save(entity);
    return toDomain(saved);
  }

  /** No pensado para extensión.
   * @param id id de la apelación
   * @return la apelación, si existe */
  @Override
  public Optional<ModerationAppeal> findById(UUID id) {
    return springDataRepository.findById(id).map(this::toDomain);
  }

  /** No pensado para extensión.
   * @param incidentId id del incidente apelado
   * @return la apelación asociada al incidente, si existe */
  @Override
  public Optional<ModerationAppeal> findByIncidentId(UUID incidentId) {
    return springDataRepository.findByIncidentId(incidentId).map(this::toDomain);
  }

  /** No pensado para extensión.
   * @param incidentId id del incidente a verificar
   * @return {@code true} si ya existe una apelación para el incidente dado */
  @Override
  public boolean existsByIncidentId(UUID incidentId) {
    return springDataRepository.existsByIncidentId(incidentId);
  }

  private ModerationAppealEntity toEntity(ModerationAppeal domain) {
    return new ModerationAppealEntity(
        domain.getId(),
        domain.getIncidentId(),
        domain.getUserId(),
        domain.getAppealReason(),
        domain.getStatus(),
        new ModerationAppealEntity.Lifecycle(domain.getCreatedAt(), domain.getUpdatedAt()));
  }

  private ModerationAppeal toDomain(ModerationAppealEntity entity) {
    return new ModerationAppeal(
        entity.getId(),
        entity.getIncidentId(),
        entity.getUserId(),
        entity.getAppealReason(),
        entity.getStatus(),
        new ModerationAppeal.Audit(entity.getCreatedAt(), entity.getUpdatedAt()));
  }
}
