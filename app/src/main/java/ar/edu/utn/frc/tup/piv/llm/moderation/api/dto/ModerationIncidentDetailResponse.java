package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Respuesta HTTP inmutable del detalle de un incidente. */
public final class ModerationIncidentDetailResponse {
  /** Identidad del incidente. */
  private final Identity identity;
  /** Clasificación del incidente. */
  private final Classification classification;
  /** Contenido del incidente. */
  private final Content contentData;
  /** Apelación asociada. */
  private final Appeal appeal;

  /** Identidad y pertenencia.
   * @param incidentId identificador único
   * @param courseId curso/cohorte propietario */
  public record Identity(
      @JsonProperty("incident_id") UUID incidentId, @JsonProperty("course_id") String courseId) { }

  /** Clasificación y resolución.
   * @param reasonCode código de motivo
   * @param resolution resolución aplicada
   * @param status estado del incidente */
  public record Classification(
      @JsonProperty("reason_code") String reasonCode,
      String resolution,
      String status) { }

  /** Contenido y marcas temporales.
   * @param createdAt momento de creación
   * @param content texto o {@code PURGED}
   * @param purgedAt momento de purga */
  public record Content(
      @JsonProperty("created_at") OffsetDateTime createdAt,
      String content,
      @JsonProperty("purged_at") OffsetDateTime purgedAt) { }

  /** Estado de la apelación.
   * @param hasAppeal indica si existe apelación
   * @param appealReason motivo de la apelación */
  public record Appeal(
      @JsonProperty("has_appeal") boolean hasAppeal,
      @JsonProperty("appeal_reason") String appealReason) { }

  /** Construye el detalle agrupando sus datos semánticos.
   * @param identityParam identidad y curso
   * @param classificationParam clasificación y resolución
   * @param contentParam contenido y fechas
   * @param appealParam estado de la apelación */
  public ModerationIncidentDetailResponse(
      Identity identityParam,
      Classification classificationParam,
      Content contentParam,
      Appeal appealParam) {
    this.identity = identityParam;
    this.classification = classificationParam;
    this.contentData = contentParam;
    this.appeal = appealParam;
  }

  /** @return identificador del incidente */
  @JsonProperty("incident_id")
  public UUID incidentId() {
    return identity.incidentId();
  }

  /** @return código de motivo */
  @JsonProperty("reason_code")
  public String reasonCode() {
    return classification.reasonCode();
  }

  /** @return resolución aplicada */
  @JsonProperty("resolution")
  public String resolution() {
    return classification.resolution();
  }

  /** @return momento de creación */
  @JsonProperty("created_at")
  public OffsetDateTime createdAt() {
    return contentData.createdAt();
  }

  /** @return contenido o {@code PURGED} */
  @JsonProperty("content")
  public String content() {
    return contentData.content();
  }

  /** @return momento de purga */
  @JsonProperty("purged_at")
  public OffsetDateTime purgedAt() {
    return contentData.purgedAt();
  }

  /** @return curso/cohorte propietario */
  @JsonProperty("course_id")
  public String courseId() {
    return identity.courseId();
  }

  /** @return estado del incidente */
  @JsonProperty("status")
  public String status() {
    return classification.status();
  }

  /** @return si existe apelación */
  @JsonProperty("has_appeal")
  public boolean hasAppeal() {
    return appeal.hasAppeal();
  }

  /** @return motivo de la apelación */
  @JsonProperty("appeal_reason")
  public String appealReason() {
    return appeal.appealReason();
  }
}
