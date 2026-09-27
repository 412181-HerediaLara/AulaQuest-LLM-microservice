package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/** Entidad raíz de dominio que representa una apelación de moderación
 * (LLM-S12-H01). Totalmente desacoplada de Spring y frameworks de persistencia
 * (ADR-019). */
public final class ModerationAppeal {

  /** Longitud mínima permitida para el motivo de apelación. */
  private static final int MIN_REASON_LENGTH = 20;
  /** Longitud máxima permitida para el motivo de apelación. */
  private static final int MAX_REASON_LENGTH = 1000;
  /** Identificador único de la apelación. */
  private final UUID id;
  /** Id del incidente de moderación apelado. */
  private final UUID incidentId;
  /** Id del alumno que presenta la apelación. */
  private final String userId;
  /** Motivo de la apelación, o {@code null} si fue purgado. */
  private final String appealReason;
  /** Estado actual de la apelación. */
  private final ModerationAppealStatus status;
  /** Momento de creación de la apelación. */
  private final OffsetDateTime createdAt;
  /** Momento de la última actualización de estado de la apelación. */
  private final OffsetDateTime updatedAt;

  /** Auditoría temporal de la apelación.
   * @param createdAt momento de creación
   * @param updatedAt momento de actualización */
  public record Audit(OffsetDateTime createdAt, OffsetDateTime updatedAt) { }

  /** @param idParam identificador único de la apelación
   * @param incidentIdParam id del incidente de moderación apelado
   * @param userIdParam id del alumno que presenta la apelación
   * @param appealReasonParam motivo de apelación
   * @param statusParam estado actual de la apelación
   * @param audit auditoría temporal de la apelación */
  public ModerationAppeal(
      UUID idParam,
      UUID incidentIdParam,
      String userIdParam,
      String appealReasonParam,
      ModerationAppealStatus statusParam,
      Audit audit) {
    this.id = Objects.requireNonNull(idParam, "id no puede ser nulo.");
    this.incidentId = Objects.requireNonNull(incidentIdParam, "incident_id no puede ser nulo.");
    if (userIdParam == null || userIdParam.isBlank()) {
      throw new IllegalArgumentException("user_id no puede ser nulo ni vacío.");
    }
    this.userId = userIdParam.trim();

    if (appealReasonParam != null
        && (appealReasonParam.trim().length() < MIN_REASON_LENGTH
            || appealReasonParam.trim().length() > MAX_REASON_LENGTH)) {
      throw new IllegalArgumentException("appeal_reason debe tener entre 20 y 1000 caracteres.");
    }
    this.appealReason = trimOrNull(appealReasonParam);
    this.status = Objects.requireNonNull(statusParam, "status no puede ser nulo.");
    Audit validatedAudit = Objects.requireNonNull(audit, "audit no puede ser nulo.");
    this.createdAt = Objects.requireNonNull(validatedAudit.createdAt(), "created_at no puede ser nulo.");
    this.updatedAt = Objects.requireNonNull(validatedAudit.updatedAt(), "updated_at no puede ser nulo.");
  }

  /** @return {@code true} si el motivo de la apelación ya fue purgado */
  public boolean isPurged() {
    return this.appealReason == null;
  }

  private static String trimOrNull(String value) {
    return value == null ? null : value.trim();
  }

  /** Devuelve una copia de la apelación con el motivo purgado.
   * @return la apelación purgada */
  public ModerationAppeal purge() {
    return new ModerationAppeal(
        this.id,
        this.incidentId,
        this.userId,
        null,
        this.status,
        new Audit(this.createdAt, OffsetDateTime.now()));
  }

  /** Crea una apelación nueva en estado {@code PENDING_REVIEW}.
   * @param incidentId id del incidente de moderación apelado
   * @param userId id del alumno que presenta la apelación
   * @param appealReason motivo de la apelación
   * @return la apelación creada */
  public static ModerationAppeal create(UUID incidentId, String userId, String appealReason) {
    OffsetDateTime now = OffsetDateTime.now();
    return new ModerationAppeal(
        UUID.randomUUID(),
        incidentId,
        userId,
        appealReason,
        ModerationAppealStatus.PENDING_REVIEW,
        new Audit(now, now));
  }

  /** Devuelve una copia de la apelación en estado {@code CONFIRMED}.
   * @return la apelación confirmada */
  public ModerationAppeal confirm() {
    return new ModerationAppeal(
        this.id,
        this.incidentId,
        this.userId,
        this.appealReason,
        ModerationAppealStatus.CONFIRMED,
        new Audit(this.createdAt, OffsetDateTime.now()));
  }

  /** Devuelve una copia de la apelación en estado {@code REVERSED}.
   * @return la apelación revertida */
  public ModerationAppeal reverse() {
    return new ModerationAppeal(
        this.id,
        this.incidentId,
        this.userId,
        this.appealReason,
        ModerationAppealStatus.REVERSED,
        new Audit(this.createdAt, OffsetDateTime.now()));
  }

  /** @param callerUserId id del usuario que hace el pedido
   * @return {@code true} si la apelación pertenece al usuario dado */
  public boolean isOwnedBy(String callerUserId) {
    return callerUserId != null && this.userId.equals(callerUserId.trim());
  }

  /** @return identificador único de la apelación */
  public UUID getId() {
    return id;
  }

  /** @return id del incidente de moderación apelado */
  public UUID getIncidentId() {
    return incidentId;
  }

  /** @return id del alumno que presenta la apelación */
  public String getUserId() {
    return userId;
  }

  /** @return motivo de la apelación, o {@code null} si fue purgado */
  public String getAppealReason() {
    return appealReason;
  }

  /** @return estado actual de la apelación */
  public ModerationAppealStatus getStatus() {
    return status;
  }

  /** @return momento de creación de la apelación */
  public OffsetDateTime getCreatedAt() {
    return createdAt;
  }

  /** @return momento de la última actualización de estado de la apelación */
  public OffsetDateTime getUpdatedAt() {
    return updatedAt;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof ModerationAppeal that)) {
      return false;
    }
    return Objects.equals(id, that.id)
        && Objects.equals(incidentId, that.incidentId)
        && Objects.equals(userId, that.userId)
        && Objects.equals(appealReason, that.appealReason)
        && status == that.status
        && Objects.equals(createdAt, that.createdAt)
        && Objects.equals(updatedAt, that.updatedAt);
  }

  @Override
  public int hashCode() {
    return Objects.hash(id, incidentId, userId, appealReason, status, createdAt, updatedAt);
  }

  @Override
  public String toString() {
    return "ModerationAppeal{"
        + "id="
        + id
        + ", incidentId="
        + incidentId
        + ", userId='"
        + userId
        + '\''
        + ", status="
        + status
        + ", createdAt="
        + createdAt
        + ", updatedAt="
        + updatedAt
        + '}';
  }
}
