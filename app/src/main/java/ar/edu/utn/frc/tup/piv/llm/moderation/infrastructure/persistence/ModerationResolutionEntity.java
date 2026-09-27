package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationResolutionType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Entidad JPA mapeada a la tabla 'moderation_resolutions' en el esquema 'llm'. */
@Entity
@Table(name = "moderation_resolutions", schema = "llm")
public final class ModerationResolutionEntity {

  /** Longitud máxima de columna para el tipo de resolución. */
  private static final int RESOLUTION_TYPE_MAX_LENGTH = 50;
  /** Longitud máxima de columna para el motivo de resolución. */
  private static final int RESOLUTION_REASON_MAX_LENGTH = 500;

  /** Identificador único de la resolución. */
  @Id
  @Column(name = "id", nullable = false, updatable = false)
  private UUID id;

  /** Id del incidente de moderación resuelto. */
  @Column(name = "incident_id", nullable = false, unique = true)
  private UUID incidentId;

  /** Id o rol de quien resolvió el incidente. */
  @Column(name = "resolved_by", nullable = false)
  private String resolvedBy;

  /** Tipo de resolución aplicada. */
  @Enumerated(EnumType.STRING)
  @Column(name = "resolution", nullable = false, length = RESOLUTION_TYPE_MAX_LENGTH)
  private ModerationResolutionType resolution;

  /** Motivo de la resolución. */
  @Column(name = "resolution_reason", nullable = false, length = RESOLUTION_REASON_MAX_LENGTH)
  private String resolutionReason;

  /** Momento en que se aplicó la resolución. */
  @Column(name = "resolved_at", nullable = false, updatable = false)
  private OffsetDateTime resolvedAt;

  /** Constructor sin argumentos requerido por JPA. */
  public ModerationResolutionEntity() {
    // Requerido por JPA.
  }

  /**
   * @param idParam identificador único de la resolución
   * @param incidentIdParam id del incidente de moderación resuelto
   * @param resolvedByParam id o rol de quien resolvió el incidente
   * @param resolutionParam tipo de resolución aplicada
   * @param resolutionReasonParam motivo de la resolución
   * @param resolvedAtParam momento en que se aplicó la resolución
   */
  public ModerationResolutionEntity(
      UUID idParam,
      UUID incidentIdParam,
      String resolvedByParam,
      ModerationResolutionType resolutionParam,
      String resolutionReasonParam,
      OffsetDateTime resolvedAtParam) {
    this.id = idParam;
    this.incidentId = incidentIdParam;
    this.resolvedBy = resolvedByParam;
    this.resolution = resolutionParam;
    this.resolutionReason = resolutionReasonParam;
    this.resolvedAt = resolvedAtParam;
  }

  /** @return identificador único de la resolución */
  public UUID getId() {
    return id;
  }

  /** @param idParam identificador único de la resolución */
  public void setId(UUID idParam) {
    this.id = idParam;
  }

  /** @return id del incidente de moderación resuelto */
  public UUID getIncidentId() {
    return incidentId;
  }

  /** @param incidentIdParam id del incidente de moderación resuelto */
  public void setIncidentId(UUID incidentIdParam) {
    this.incidentId = incidentIdParam;
  }

  /** @return id o rol de quien resolvió el incidente */
  public String getResolvedBy() {
    return resolvedBy;
  }

  /** @param resolvedByParam id o rol de quien resolvió el incidente */
  public void setResolvedBy(String resolvedByParam) {
    this.resolvedBy = resolvedByParam;
  }

  /** @return tipo de resolución aplicada */
  public ModerationResolutionType getResolution() {
    return resolution;
  }

  /** @param resolutionParam tipo de resolución aplicada */
  public void setResolution(ModerationResolutionType resolutionParam) {
    this.resolution = resolutionParam;
  }

  /** @return motivo de la resolución */
  public String getResolutionReason() {
    return resolutionReason;
  }

  /** @param resolutionReasonParam motivo de la resolución */
  public void setResolutionReason(String resolutionReasonParam) {
    this.resolutionReason = resolutionReasonParam;
  }

  /** @return momento en que se aplicó la resolución */
  public OffsetDateTime getResolvedAt() {
    return resolvedAt;
  }

  /** @param resolvedAtParam momento en que se aplicó la resolución */
  public void setResolvedAt(OffsetDateTime resolvedAtParam) {
    this.resolvedAt = resolvedAtParam;
  }
}
