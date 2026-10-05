package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationAppealStatus;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Respuesta HTTP inmutable de una apelación de moderación. */
public final class ModerationAppealResponse {
  /** Identidad de la apelación. */
  private final Identity identity;
  /** Estado funcional de la apelación. */
  private final Details details;
  /** Marcas temporales de auditoría. */
  private final Audit audit;

  /** Identidad de la apelación y del incidente asociado.
   * @param appealId identificador de la apelación
   * @param incidentId incidente apelado
   * @param userId alumno que presenta la apelación */
  public record Identity(
      @JsonProperty("appeal_id") UUID appealId,
      @JsonProperty("incident_id") UUID incidentId,
      @JsonProperty("user_id") String userId) { }

  /** Estado funcional de la apelación.
   * @param appealReason motivo de la apelación
   * @param status estado actual */
  public record Details(
      @JsonProperty("appeal_reason") String appealReason, ModerationAppealStatus status) { }

  /** Marcas temporales de auditoría.
   * @param createdAt momento de creación
   * @param updatedAt última actualización */
  public record Audit(
      @JsonProperty("created_at") OffsetDateTime createdAt,
      @JsonProperty("updated_at") OffsetDateTime updatedAt) { }

  /** Construye la respuesta agrupando identidad, estado y auditoría.
   * @param identityParam identidad de la apelación
   * @param detailsParam estado funcional
   * @param auditParam marcas temporales */
  public ModerationAppealResponse(
      Identity identityParam, Details detailsParam, Audit auditParam) {
    this.identity = identityParam;
    this.details = detailsParam;
    this.audit = auditParam;
  }

  /** @return identificador único de la apelación */
  @JsonProperty("appeal_id")
  public UUID appealId() {
    return identity.appealId();
  }

  /** @return id del incidente apelado */
  @JsonProperty("incident_id")
  public UUID incidentId() {
    return identity.incidentId();
  }

  /** @return id del alumno apelante */
  @JsonProperty("user_id")
  public String userId() {
    return identity.userId();
  }

  /** @return motivo de la apelación */
  @JsonProperty("appeal_reason")
  public String appealReason() {
    return details.appealReason();
  }

  /** @return estado actual */
  @JsonProperty("status")
  public ModerationAppealStatus status() {
    return details.status();
  }

  /** @return momento de creación */
  @JsonProperty("created_at")
  public OffsetDateTime createdAt() {
    return audit.createdAt();
  }

  /** @return última actualización */
  @JsonProperty("updated_at")
  public OffsetDateTime updatedAt() {
    return audit.updatedAt();
  }
}
