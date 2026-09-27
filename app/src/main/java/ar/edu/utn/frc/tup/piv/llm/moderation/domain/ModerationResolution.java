package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/** Entidad raíz de dominio que representa la resolución inmutable de un
 * incidente de moderación (LLM-S12-H02). Desacoplada de frameworks de
 * persistencia (ADR-019). */
public final class ModerationResolution {

  /** Longitud mínima permitida para el motivo de resolución. */
  private static final int MIN_REASON_LENGTH = 20;
  /** Longitud máxima permitida para el motivo de resolución. */
  private static final int MAX_REASON_LENGTH = 500;
  /** Identificador único de la resolución. */
  private final UUID id;
  /** Id del incidente de moderación resuelto. */
  private final UUID incidentId;
  /** Id o rol de quien resolvió el incidente. */
  private final String resolvedBy;
  /** Tipo de resolución aplicada (confirmación o reversión). */
  private final ModerationResolutionType resolution;
  /** Motivo de la resolución, o {@code null} si fue purgado. */
  private final String resolutionReason;
  /** Momento en que se aplicó la resolución. */
  private final OffsetDateTime resolvedAt;

  /** @param idParam identificador único de la resolución
   * @param incidentIdParam id del incidente de moderación resuelto
   * @param resolvedByParam id o rol de quien resolvió el incidente
   * @param resolutionParam tipo de resolución aplicada
   * @param resolutionReasonParam motivo, o {@code null}; longitud acotada
   * @param resolvedAtParam momento de resolución, o ahora si {@code null} */
  public ModerationResolution(
      UUID idParam,
      UUID incidentIdParam,
      String resolvedByParam,
      ModerationResolutionType resolutionParam,
      String resolutionReasonParam,
      OffsetDateTime resolvedAtParam) {
    this.id = Objects.requireNonNull(idParam, "id no puede ser nulo.");
    this.incidentId = Objects.requireNonNull(incidentIdParam, "incident_id no puede ser nulo.");
    if (resolvedByParam == null || resolvedByParam.isBlank()) {
      throw new IllegalArgumentException("resolved_by no puede ser nulo ni vacío.");
    }
    this.resolvedBy = resolvedByParam.trim();
    this.resolution = Objects.requireNonNull(resolutionParam, "resolution no puede ser nulo.");
    if (resolutionReasonParam != null
        && (resolutionReasonParam.trim().length() < MIN_REASON_LENGTH
            || resolutionReasonParam.trim().length() > MAX_REASON_LENGTH)) {
      throw new IllegalArgumentException("resolution_reason debe tener entre 20 y 500 caracteres.");
    }
    this.resolutionReason =
        java.util.Optional.ofNullable(resolutionReasonParam).map(String::trim).orElse(null);
    this.resolvedAt = resolvedAtParam != null ? resolvedAtParam : OffsetDateTime.now();
  }

  /** @return {@code true} si el motivo de la resolución ya fue purgado */
  public boolean isPurged() {
    return this.resolutionReason == null;
  }

  /** Devuelve una copia de la resolución con el motivo purgado.
   * @return la resolución purgada */
  public ModerationResolution purge() {
    return new ModerationResolution(
        this.id, this.incidentId, this.resolvedBy, this.resolution, null, this.resolvedAt);
  }

  /** Crea una resolución nueva con la hora actual.
   * @param incidentId id del incidente de moderación resuelto
   * @param resolvedBy id o rol de quien resuelve el incidente
   * @param resolution tipo de resolución aplicada
   * @param resolutionReason motivo de la resolución
   * @return la resolución creada */
  public static ModerationResolution create(
      UUID incidentId,
      String resolvedBy,
      ModerationResolutionType resolution,
      String resolutionReason) {
    return new ModerationResolution(
        UUID.randomUUID(),
        incidentId,
        resolvedBy,
        resolution,
        resolutionReason,
        OffsetDateTime.now());
  }

  /** @return {@code true} si la resolución es de tipo reversión */
  public boolean isReversed() {
    return this.resolution == ModerationResolutionType.REVERSED;
  }

  /** @return {@code true} si la resolución es de tipo confirmación */
  public boolean isConfirmed() {
    return this.resolution == ModerationResolutionType.CONFIRMED;
  }

  /** @return identificador único de la resolución */
  public UUID getId() {
    return id;
  }

  /** @return id del incidente de moderación resuelto */
  public UUID getIncidentId() {
    return incidentId;
  }

  /** @return id o rol de quien resolvió el incidente */
  public String getResolvedBy() {
    return resolvedBy;
  }

  /** @return tipo de resolución aplicada */
  public ModerationResolutionType getResolution() {
    return resolution;
  }

  /** @return motivo de la resolución, o {@code null} si fue purgado */
  public String getResolutionReason() {
    return resolutionReason;
  }

  /** @return momento en que se aplicó la resolución */
  public OffsetDateTime getResolvedAt() {
    return resolvedAt;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof ModerationResolution that)) {
      return false;
    }
    return Objects.equals(id, that.id)
        && Objects.equals(incidentId, that.incidentId)
        && Objects.equals(resolvedBy, that.resolvedBy)
        && resolution == that.resolution
        && Objects.equals(resolutionReason, that.resolutionReason)
        && Objects.equals(resolvedAt, that.resolvedAt);
  }

  @Override
  public int hashCode() {
    return Objects.hash(id, incidentId, resolvedBy, resolution, resolutionReason, resolvedAt);
  }

  @Override
  public String toString() {
    return "ModerationResolution{"
        + "id="
        + id
        + ", incidentId="
        + incidentId
        + ", resolvedBy='"
        + resolvedBy
        + '\''
        + ", resolution="
        + resolution
        + ", resolvedAt="
        + resolvedAt
        + '}';
  }
}
