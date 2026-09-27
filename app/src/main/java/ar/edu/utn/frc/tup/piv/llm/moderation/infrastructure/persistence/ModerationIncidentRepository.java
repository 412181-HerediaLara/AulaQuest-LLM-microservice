package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationIncident;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationIncidentRepositoryPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** Adaptador de persistencia que implementa {@link
 * ModerationIncidentRepositoryPort} delegando en Spring Data JPA. */
@Repository
public class ModerationIncidentRepository implements ModerationIncidentRepositoryPort {

  /** Tamaño de página usado para traducir offset/limit a paginación Spring Data. */
  private static final int DEFAULT_PAGE_SIZE = 20;
  /** Repositorio Spring Data JPA delegado. */
  private final SpringDataModerationIncidentRepository springDataRepository;

  /** @param springDataRepositoryParam repositorio Spring Data JPA delegado */
  public ModerationIncidentRepository(SpringDataModerationIncidentRepository springDataRepositoryParam) {
    this.springDataRepository = springDataRepositoryParam;
  }

  /** No pensado para extensión.
   * @param id id del incidente
   * @return el incidente, si existe */
  @Override
  public Optional<ModerationIncident> findById(UUID id) {
    return springDataRepository.findById(id).map(this::toDomain);
  }

  /** No pensado para extensión.
   * @param incident incidente a persistir
   * @return el incidente persistido */
  @Override
  public ModerationIncident save(ModerationIncident incident) {
    ModerationIncidentEntity entity = toEntity(incident);
    ModerationIncidentEntity saved = springDataRepository.save(entity);
    return toDomain(saved);
  }

  /** Traduce offset/limit a paginación Spring Data (página = offset/limit). No.
   * @param courseId id de curso/cohorte por el que filtrar
   * @param status estado del incidente por el que filtrar
   * @param offset cantidad de resultados a saltear
   * @param limit cantidad máxima de resultados a devolver
   * @return la página de incidentes que matchea el filtro, ordenada */
  @Override
  public java.util.List<ModerationIncident> findByCourseIdAndStatus(
      String courseId, String status, int offset, int limit) {
    int pageSize = limit > 0 ? limit : DEFAULT_PAGE_SIZE;
    int pageNumber = offset > 0 ? offset / pageSize : 0;
    org.springframework.data.domain.PageRequest pageRequest =
        org.springframework.data.domain.PageRequest.of(
            pageNumber,
            pageSize,
            org.springframework.data.domain.Sort.by(
                org.springframework.data.domain.Sort.Direction.DESC, "createdAt"));
    return springDataRepository
        .findByCourseIdAndStatusFilter(courseId, status, pageRequest)
        .map(this::toDomain)
        .getContent();
  }

  /** No pensado para extensión.
   * @param courseId id de curso/cohorte por el que filtrar
   * @param status estado del incidente por el que filtrar
   * @return la cantidad total de incidentes que matchea el filtro */
  @Override
  public long countByCourseIdAndStatus(String courseId, String status) {
    return springDataRepository.countByCourseIdAndStatusFilter(courseId, status);
  }

  private ModerationIncidentEntity toEntity(ModerationIncident domain) {
    return new ModerationIncidentEntity(
        domain.getId(),
        new ModerationIncidentEntity.IncidentContext(
            domain.getMessageId(), domain.getUserId(), domain.getCourseId()),
        domain.getStatus(),
        domain.getReasonCode(),
        domain.getMessagePreview(),
        new ModerationIncidentEntity.Lifecycle(domain.getCreatedAt(), domain.getPurgedAt()));
  }

  private ModerationIncident toDomain(ModerationIncidentEntity entity) {
    return new ModerationIncident(
        entity.getId(),
        new ModerationIncident.IncidentContext(
            entity.getMessageId(), entity.getUserId(), entity.getCourseId()),
        entity.getStatus(),
        entity.getReasonCode(),
        entity.getMessagePreview(),
        new ModerationIncident.Lifecycle(entity.getCreatedAt(), entity.getPurgedAt()));
  }
}
