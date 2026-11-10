package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Entidad JPA mapeada a la tabla 'moderation_retention_policies' en el esquema
 * 'llm' (LLM-S13-H02 / T1). */
@Entity
@Table(name = "moderation_retention_policies", schema = "llm")
public final class ModerationRetentionPolicyEntity {

  /** Longitud máxima de columna para el tipo de incidente y la severidad. */
  private static final int TYPE_MAX_LENGTH = 50;
  /** Longitud máxima de columna para quien actualizó la política. */
  private static final int UPDATED_BY_MAX_LENGTH = 255;

  /** Identificador único de la política. */
  @Id
  @Column(name = "id", nullable = false, updatable = false)
  private UUID id;

  /** Organización dueña de la política. */
  @Column(name = "organization_id", nullable = false, updatable = false)
  private UUID organizationId;

  /** Tipo de incidente al que aplica la política. */
  @Column(name = "incident_type", nullable = false, length = TYPE_MAX_LENGTH)
  private String incidentType;

  /** Severidad del incidente al que aplica la política. */
  @Column(name = "severity", nullable = false, length = TYPE_MAX_LENGTH)
  private String severity;

  /** Cantidad de días que se retiene la evidencia antes de purgarla. */
  @Column(name = "retention_days", nullable = false)
  private int retentionDays;

  /** Momento de la última actualización de la política. */
  @Column(name = "updated_at", nullable = false)
  private OffsetDateTime updatedAt;

  /** Id o rol de quien actualizó la política por última vez. */
  @Column(name = "updated_by", nullable = false, length = UPDATED_BY_MAX_LENGTH)
  private String updatedBy;

  /** Número de versión optimista de la política. */
  @Version
  @Column(name = "version", nullable = false)
  private long version;

  /** Auditoría de actualización y versión optimista.
   * @param updatedAt momento de actualización
   * @param updatedBy actor que actualizó
   * @param version versión optimista */
  public record Audit(OffsetDateTime updatedAt, String updatedBy, long version) { }

  /** Constructor sin argumentos requerido por JPA. */
  public ModerationRetentionPolicyEntity() {
    // Requerido por JPA.
  }

  /** @param idParam identificador único de la política
   * @param incidentTypeParam tipo de incidente al que aplica la política
   * @param severityParam severidad del incidente al que aplica la política
   * @param retentionDaysParam cantidad de días que se retiene la evidencia
   * @param audit auditoría y versión optimista */
  public ModerationRetentionPolicyEntity(
      UUID idParam,
      String incidentTypeParam,
      String severityParam,
      int retentionDaysParam,
      Audit audit) {
    this.id = idParam;
    this.incidentType = incidentTypeParam;
    this.severity = severityParam != null ? severityParam : "DEFAULT";
    this.retentionDays = retentionDaysParam;
    this.updatedAt = audit.updatedAt() != null ? audit.updatedAt() : OffsetDateTime.now();
    this.updatedBy = audit.updatedBy() != null ? audit.updatedBy() : "SYSTEM";
    this.version = audit.version();
  }

  /** @return la organización dueña de la política */
  public UUID getOrganizationId() {
    return organizationId;
  }

  /** @param organizationIdParam organización dueña de la política */
  public void setOrganizationId(UUID organizationIdParam) {
    this.organizationId = organizationIdParam;
  }

  /** @return identificador único de la política */
  public UUID getId() {
    return id;
  }

  /** @param idParam identificador único de la política */
  public void setId(UUID idParam) {
    this.id = idParam;
  }

  /** @return tipo de incidente al que aplica la política */
  public String getIncidentType() {
    return incidentType;
  }

  /** @param incidentTypeParam tipo de incidente al que aplica la política */
  public void setIncidentType(String incidentTypeParam) {
    this.incidentType = incidentTypeParam;
  }

  /** @return severidad del incidente al que aplica la política */
  public String getSeverity() {
    return severity;
  }

  /** @param severityParam severidad del incidente al que aplica la política */
  public void setSeverity(String severityParam) {
    this.severity = severityParam;
  }

  /** @return cantidad de días que se retiene la evidencia antes de purgarla */
  public int getRetentionDays() {
    return retentionDays;
  }

  /** @param retentionDaysParam cantidad de días que se retiene la evidencia */
  public void setRetentionDays(int retentionDaysParam) {
    this.retentionDays = retentionDaysParam;
  }

  /** @return momento de la última actualización de la política */
  public OffsetDateTime getUpdatedAt() {
    return updatedAt;
  }

  /** @param updatedAtParam momento de la última actualización de la política */
  public void setUpdatedAt(OffsetDateTime updatedAtParam) {
    this.updatedAt = updatedAtParam;
  }

  /** @return id o rol de quien actualizó la política por última vez */
  public String getUpdatedBy() {
    return updatedBy;
  }

  /** @param updatedByParam id o rol de quien actualizó la política por última */
  public void setUpdatedBy(String updatedByParam) {
    this.updatedBy = updatedByParam;
  }

  /** @return número de versión optimista de la política */
  public long getVersion() {
    return version;
  }

  /** @param versionParam número de versión optimista de la política */
  public void setVersion(long versionParam) {
    this.version = versionParam;
  }
}
