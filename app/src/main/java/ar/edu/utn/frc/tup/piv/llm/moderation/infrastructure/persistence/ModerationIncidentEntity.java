package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Entidad JPA mapeada a la tabla 'moderation_incidents' en el esquema. */
@Entity
@Table(name = "moderation_incidents", schema = "llm")
public final class ModerationIncidentEntity {

  /** Longitud máxima de columna para el estado del incidente. */
  private static final int STATUS_MAX_LENGTH = 50;
  /** Longitud máxima de columna para el código de motivo del incidente. */
  private static final int REASON_CODE_MAX_LENGTH = 100;

  /** Identificador único del incidente. */
  @Id
  @Column(name = "id", nullable = false, updatable = false)
  private UUID id;

  /** Id del mensaje moderado. */
  @Column(name = "message_id")
  private String messageId;

  /** Id del alumno autor del mensaje. */
  @Column(name = "user_id", nullable = false)
  private String userId;

  /** Id de curso/cohorte al que pertenece el mensaje. */
  @Column(name = "course_id")
  private String courseId;

  /** Estado del incidente. */
  @Column(name = "status", nullable = false, length = STATUS_MAX_LENGTH)
  private String status;

  /** Código de motivo de la detección que originó el incidente. */
  @Column(name = "reason_code", length = REASON_CODE_MAX_LENGTH)
  private String reasonCode;

  /** Vista previa (recortada) del mensaje moderado, o {@code null} si fue
   * purgada. */
  @Column(name = "message_preview", columnDefinition = "TEXT")
  private String messagePreview;

  /** Momento de creación del incidente. */
  @Column(name = "created_at", nullable = false, updatable = false)
  private OffsetDateTime createdAt;

  /** Momento en que se purgó el detalle del incidente, o {@code null} si no fue
   * purgado. */
  @Column(name = "purged_at")
  private OffsetDateTime purgedAt;

  /**
   * Organización del curso del incidente; nula si el curso no tiene dueña
   *     registrada.
   */
  @Column(name = "organization_id", insertable = false, updatable = false)
  private UUID organizationId;

  /** A qué mensaje, alumno y curso pertenece el incidente.
   * @param messageId id del mensaje moderado
   * @param userId id del alumno autor del mensaje
   * @param courseId id de curso/cohorte al que pertenece el mensaje */
  public record IncidentContext(String messageId, String userId, String courseId) { }

  /** Fechas de creación y purga del incidente.
   * @param createdAt momento de creación
   * @param purgedAt momento de purga, o {@code null} */
  public record Lifecycle(OffsetDateTime createdAt, OffsetDateTime purgedAt) { }

  /** Constructor sin argumentos requerido por JPA. */
  public ModerationIncidentEntity() {
    // Requerido por JPA.
  }

  /** @param idParam identificador único del incidente
   * @param context mensaje, alumno y curso del incidente
   * @param statusParam estado del incidente
   * @param reasonCodeParam código de motivo de la detección que originó esto
   * @param messagePreviewParam vista previa (recortada) del mensaje moderado
   * @param createdAtParam momento de creación del incidente */
  public ModerationIncidentEntity(
      UUID idParam,
      IncidentContext context,
      String statusParam,
      String reasonCodeParam,
      String messagePreviewParam,
      OffsetDateTime createdAtParam) {
    this(
        idParam,
        context,
        statusParam,
        reasonCodeParam,
        messagePreviewParam,
        new Lifecycle(createdAtParam, null));
  }

  /** @param idParam identificador único del incidente
   * @param context mensaje, alumno y curso del incidente
   * @param statusParam estado del incidente
   * @param reasonCodeParam código de motivo de la detección que originó esto
   * @param messagePreviewParam preview del mensaje, o {@code null} si purgado
   * @param lifecycle fechas de creación y purga */
  public ModerationIncidentEntity(
      UUID idParam,
      IncidentContext context,
      String statusParam,
      String reasonCodeParam,
      String messagePreviewParam,
      Lifecycle lifecycle) {
    this.id = idParam;
    this.messageId = context.messageId();
    this.userId = context.userId();
    this.courseId = context.courseId();
    this.status = statusParam;
    this.reasonCode = reasonCodeParam;
    this.messagePreview = messagePreviewParam;
    this.createdAt = lifecycle.createdAt();
    this.purgedAt = lifecycle.purgedAt();
  }

  /** @return identificador único del incidente */
  public UUID getId() {
    return id;
  }

  /** @param idParam identificador único del incidente */
  public void setId(UUID idParam) {
    this.id = idParam;
  }

  /** @return id del mensaje moderado */
  public String getMessageId() {
    return messageId;
  }

  /** @param messageIdParam id del mensaje moderado */
  public void setMessageId(String messageIdParam) {
    this.messageId = messageIdParam;
  }

  /** @return id del alumno autor del mensaje */
  public String getUserId() {
    return userId;
  }

  /** @param userIdParam id del alumno autor del mensaje */
  public void setUserId(String userIdParam) {
    this.userId = userIdParam;
  }

  /** @return id de curso/cohorte al que pertenece el mensaje */
  public String getCourseId() {
    return courseId;
  }

  /** @param courseIdParam id de curso/cohorte al que pertenece el mensaje */
  public void setCourseId(String courseIdParam) {
    this.courseId = courseIdParam;
  }

  /** @return estado del incidente */
  public String getStatus() {
    return status;
  }

  /** @param statusParam estado del incidente */
  public void setStatus(String statusParam) {
    this.status = statusParam;
  }

  /** @return código de motivo de la detección que originó el incidente */
  public String getReasonCode() {
    return reasonCode;
  }

  /** @param reasonCodeParam código de motivo de la detección que originó */
  public void setReasonCode(String reasonCodeParam) {
    this.reasonCode = reasonCodeParam;
  }

  /** @return preview del mensaje moderado, o {@code null} si fue purgado */
  public String getMessagePreview() {
    return messagePreview;
  }

  /** @param messagePreviewParam vista previa (recortada) del mensaje moderado */
  public void setMessagePreview(String messagePreviewParam) {
    this.messagePreview = messagePreviewParam;
  }

  /** @return momento de creación del incidente */
  public OffsetDateTime getCreatedAt() {
    return createdAt;
  }

  /** @param createdAtParam momento de creación del incidente */
  public void setCreatedAt(OffsetDateTime createdAtParam) {
    this.createdAt = createdAtParam;
  }

  /** @return la organización del incidente, o {@code null} si su curso no tiene dueña */
  public UUID getOrganizationId() {
    return organizationId;
  }

  /**
   * @param organizationIdParam organización del incidente (la fija la base al
   *     insertar)
   */
  public void setOrganizationId(UUID organizationIdParam) {
    this.organizationId = organizationIdParam;
  }

  /** @return momento en que se purgó el detalle del incidente, o {@code null} */
  public OffsetDateTime getPurgedAt() {
    return purgedAt;
  }

  /** @param purgedAtParam momento en que se purgó el detalle del incidente */
  public void setPurgedAt(OffsetDateTime purgedAtParam) {
    this.purgedAt = purgedAtParam;
  }
}
