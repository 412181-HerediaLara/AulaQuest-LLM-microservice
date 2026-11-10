package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** Repositorio Spring Data JPA para la entidad de incidentes de moderación. */
@Repository
public interface SpringDataModerationIncidentRepository
    extends JpaRepository<ModerationIncidentEntity, UUID> {

  /** @param courseId id de curso/cohorte por el que filtrar
   * @param status estado por el que filtrar (PENDING_REVIEW también incluye
   * @param pageable paginación y orden solicitados
   * @return la página de incidentes que matchea el filtro */
  @Query(
      """
          SELECT i FROM ModerationIncidentEntity i
          WHERE i.courseId = :courseId
          AND (
              (:status = 'PENDING_REVIEW' AND (i.status = 'PENDING_REVIEW' OR i.status = 'BLOCK'))
              OR (:status != 'PENDING_REVIEW' AND i.status = :status)
              OR (:status IS NULL)
          )
          ORDER BY i.createdAt DESC
      """)
  Page<ModerationIncidentEntity> findByCourseIdAndStatusFilter(
      @Param("courseId") String courseId, @Param("status") String status, Pageable pageable);

  /** @param courseId id de curso/cohorte por el que filtrar
   * @param status estado por el que filtrar (PENDING_REVIEW también incluye
   * @return la cantidad total de incidentes que matchea el filtro */
  @Query(
      """
          SELECT COUNT(i) FROM ModerationIncidentEntity i
          WHERE i.courseId = :courseId
          AND (
              (:status = 'PENDING_REVIEW' AND (i.status = 'PENDING_REVIEW' OR i.status = 'BLOCK'))
              OR (:status != 'PENDING_REVIEW' AND i.status = :status)
              OR (:status IS NULL)
          )
      """)
  long countByCourseIdAndStatusFilter(
      @Param("courseId") String courseId, @Param("status") String status);

  /**
   * @return las organizaciones con incidentes sin purgar; incluye {@code null}
   *     para los sin dueña
   */
  @Query("SELECT DISTINCT i.organizationId FROM ModerationIncidentEntity i WHERE i.purgedAt IS NULL")
  java.util.List<UUID> findOrganizationsWithUnpurged();

  /** @param organizationId organización, o {@code null} para los sin dueña
   * @param cutoff instante de corte: solo incidentes creados en o antes
   * @param status estado por el que filtrar, o {@code null} para cualquier
   * @return los no purgados de esa organización anteriores al cutoff */
  @Query(
      """
          SELECT i FROM ModerationIncidentEntity i
          WHERE i.purgedAt IS NULL
          AND i.createdAt <= :cutoff
          AND (:status IS NULL OR i.status = :status)
          AND (i.organizationId = :organizationId
            OR (i.organizationId IS NULL AND :organizationId IS NULL))
      """)
  java.util.List<ModerationIncidentEntity> findUnpurgedBefore(
      @Param("organizationId") UUID organizationId,
      @Param("cutoff") java.time.OffsetDateTime cutoff, @Param("status") String status);

  /** @param cutoff instante de corte: solo incidentes creados en o antes
   * @return los incidentes no purgados anteriores al cutoff, de cualquier */
  @Query(
      """
          SELECT i FROM ModerationIncidentEntity i
          WHERE i.purgedAt IS NULL
          AND i.createdAt <= :cutoff
      """)
  java.util.List<ModerationIncidentEntity> findAllUnpurgedBefore(
      @Param("cutoff") java.time.OffsetDateTime cutoff);

  /** Purga (a {@code NULL}) el preview de mensaje de los incidentes dados.
   * @param incidentIds ids de incidentes a purgar
   * @param purgedAt momento a registrar como fecha de purga
   * @return cantidad de incidentes purgados */
  @org.springframework.data.jpa.repository.Modifying
  @Query(
      """
          UPDATE ModerationIncidentEntity i
          SET i.messagePreview = NULL, i.purgedAt = :purgedAt
          WHERE i.id IN :incidentIds
      """)
  int purgeIncidentsByIds(
      @Param("incidentIds") java.util.Collection<UUID> incidentIds,
      @Param("purgedAt") java.time.OffsetDateTime purgedAt);
}
