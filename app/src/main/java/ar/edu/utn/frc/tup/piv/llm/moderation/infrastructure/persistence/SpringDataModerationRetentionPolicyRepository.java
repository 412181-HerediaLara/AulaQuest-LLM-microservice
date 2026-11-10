package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Repositorio Spring Data JPA para la política de retención de evidencia de
 * moderación (LLM-S13-H02 / T1). */
@Repository
public interface SpringDataModerationRetentionPolicyRepository
    extends JpaRepository<ModerationRetentionPolicyEntity, UUID> {

  /** @param incidentType tipo de incidente a buscar
   * @param severity severidad del incidente a buscar
   * @return la política para ese tipo y severidad, si existe */
  Optional<ModerationRetentionPolicyEntity> findByIncidentTypeAndSeverity(
      String incidentType, String severity);

  /** @param incidentType tipo de incidente a buscar
   * @return la política para ese tipo de incidente, si existe */
  Optional<ModerationRetentionPolicyEntity> findByIncidentType(String incidentType);

  /** @param organizationId organización dueña de la política
   * @param incidentType tipo de incidente a buscar
   * @return la política de esa organización para ese tipo, si la tiene */
  Optional<ModerationRetentionPolicyEntity> findByOrganizationIdAndIncidentType(
      UUID organizationId, String incidentType);
}
