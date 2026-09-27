package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationAppealStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Entidad JPA mapeada a la tabla 'moderation_appeals' en el esquema 'llm'. */
@Entity
@Table(name = "moderation_appeals", schema = "llm")
public final class ModerationAppealEntity {

  /** Longitud máxima de columna para el motivo de apelación. */
  private static final int APPEAL_REASON_MAX_LENGTH = 1000;
  /** Longitud máxima de columna para el estado de la apelación. */
  private static final int STATUS_MAX_LENGTH = 50;

  /** Identificador único de la apelación. */
  @Id
  @Column(name = "id", nullable = false, updatable = false)
  private UUID id;

  /** Id del incidente de moderación apelado. */
  @Column(name = "incident_id", nullable = false, unique = true)
  private UUID incidentId;

  /** Id del alumno que presenta la apelación. */
  @Column(name = "user_id", nullable = false)
  private String userId;

  /** Motivo de la apelación. */
  @Column(name = "appeal_reason", nullable = false, length = APPEAL_REASON_MAX_LENGTH)
  private String appealReason;

  /** Estado actual de la apelación. */
  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false, length = STATUS_MAX_LENGTH)
  private ModerationAppealStatus status;

  /** Momento de creación de la apelación. */
  @Column(name = "created_at", nullable = false, updatable = false)
  private OffsetDateTime createdAt;

  /** Momento de la última actualización de estado de la apelación. */
  @Column(name = "updated_at", nullable = false)
  private OffsetDateTime updatedAt;

  /** Fechas de creación y actualización de la apelación.
   * @param createdAt momento de creación
   * @param updatedAt última actualización */
  public record Lifecycle(OffsetDateTime createdAt, OffsetDateTime updatedAt) { }

  /** Constructor sin argumentos requerido por JPA. */
  public ModerationAppealEntity() {
    // Requerido por JPA.
  }

  /** @param idParam identificador único de la apelación
   * @param incidentIdParam id del incidente de moderación apelado
   * @param userIdParam id del alumno que presenta la apelación
   * @param appealReasonParam motivo de la apelación
   * @param statusParam estado actual de la apelación
   * @param lifecycle fechas de creación y actualización */
  public ModerationAppealEntity(
      UUID idParam,
      UUID incidentIdParam,
      String userIdParam,
      String appealReasonParam,
      ModerationAppealStatus statusParam,
      Lifecycle lifecycle) {
    this.id = idParam;
    this.incidentId = incidentIdParam;
    this.userId = userIdParam;
    this.appealReason = appealReasonParam;
    this.status = statusParam;
    this.createdAt = lifecycle.createdAt();
    this.updatedAt = lifecycle.updatedAt();
  }

  /** @return identificador único de la apelación */
  public UUID getId() {
    return id;
  }

  /** @param idParam identificador único de la apelación */
  public void setId(UUID idParam) {
    this.id = idParam;
  }

  /** @return id del incidente de moderación apelado */
  public UUID getIncidentId() {
    return incidentId;
  }

  /** @param incidentIdParam id del incidente de moderación apelado */
  public void setIncidentId(UUID incidentIdParam) {
    this.incidentId = incidentIdParam;
  }

  /** @return id del alumno que presenta la apelación */
  public String getUserId() {
    return userId;
  }

  /** @param userIdParam id del alumno que presenta la apelación */
  public void setUserId(String userIdParam) {
    this.userId = userIdParam;
  }

  /** @return motivo de la apelación */
  public String getAppealReason() {
    return appealReason;
  }

  /** @param appealReasonParam motivo de la apelación */
  public void setAppealReason(String appealReasonParam) {
    this.appealReason = appealReasonParam;
  }

  /** @return estado actual de la apelación */
  public ModerationAppealStatus getStatus() {
    return status;
  }

  /** @param statusParam estado actual de la apelación */
  public void setStatus(ModerationAppealStatus statusParam) {
    this.status = statusParam;
  }

  /** @return momento de creación de la apelación */
  public OffsetDateTime getCreatedAt() {
    return createdAt;
  }

  /** @param createdAtParam momento de creación de la apelación */
  public void setCreatedAt(OffsetDateTime createdAtParam) {
    this.createdAt = createdAtParam;
  }

  /** @return momento de la última actualización de estado de la apelación */
  public OffsetDateTime getUpdatedAt() {
    return updatedAt;
  }

  /** @param updatedAtParam momento de la última actualización de estado */
  public void setUpdatedAt(OffsetDateTime updatedAtParam) {
    this.updatedAt = updatedAtParam;
  }
}
