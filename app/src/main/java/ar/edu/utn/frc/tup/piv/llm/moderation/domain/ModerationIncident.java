package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/** Representación en el dominio de un incidente de moderación (LLM-S11-H01 /
 * LLM-S12-H01). */
public final class ModerationIncident {

  /** Identificador único del incidente. */
  private final UUID id;
  /** Id del mensaje moderado. */
  private final String messageId;
  /** Id del alumno autor del mensaje. */
  private final String userId;
  /** Id de curso/cohorte al que pertenece el mensaje. */
  private final String courseId;
  /** Estado: {@code BLOCK}, {@code CONFIRMED} o {@code REVERSED}. */
  private final String status;
  /** Código de motivo de la detección que originó el incidente. */
  private final String reasonCode;
  /** Vista previa (recortada) del mensaje moderado, o {@code null} si fue
   * purgada. */
  private final String messagePreview;
  /** Momento de creación del incidente. */
  private final OffsetDateTime createdAt;
  /** Momento de purga del detalle, o {@code null} si no fue purgado. */
  private final OffsetDateTime purgedAt;

  /** A qué mensaje, alumno y curso pertenece el incidente.
   * @param messageId id del mensaje moderado
   * @param userId id del alumno autor del mensaje
   * @param courseId id de curso/cohorte al que pertenece el mensaje */
  public record IncidentContext(String messageId, String userId, String courseId) { }

  /** @param reasonCode código de motivo que originó el bloqueo
   * @param preview vista previa recortada del mensaje bloqueado */
  public record BlockDetails(String reasonCode, String preview) { }

  /** Fechas de creación y purga del incidente.
   * @param createdAt momento de creación
   * @param purgedAt momento de purga, o {@code null} */
  public record Lifecycle(OffsetDateTime createdAt, OffsetDateTime purgedAt) { }

  /** @param idParam identificador único del incidente
   * @param context mensaje, alumno y curso del incidente
   * @param statusParam estado (BLOCK, CONFIRMED o REVERSED)
   * @param reasonCodeParam código de motivo de la detección que lo originó
   * @param messagePreviewParam vista previa (recortada) del mensaje
   * @param createdAtParam momento de creación del incidente */
  public ModerationIncident(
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
   * @param statusParam estado (BLOCK, CONFIRMED o REVERSED)
   * @param reasonCodeParam código de motivo de la detección que lo originó
   * @param messagePreviewParam vista previa (recortada) del mensaje
   * @param lifecycle fechas de creación y purga */
  public ModerationIncident(
      UUID idParam,
      IncidentContext context,
      String statusParam,
      String reasonCodeParam,
      String messagePreviewParam,
      Lifecycle lifecycle) {
    this.id = Objects.requireNonNull(idParam, "id no puede ser nulo.");
    String contextUserId = context.userId();
    if (contextUserId == null || contextUserId.isBlank()) {
      throw new IllegalArgumentException("user_id no puede ser nulo ni vacío.");
    }
    this.userId = contextUserId.trim();
    this.messageId = context.messageId();
    this.courseId = context.courseId();
    this.status = statusParam != null ? statusParam.trim() : "BLOCK";
    this.reasonCode = reasonCodeParam;
    this.messagePreview = messagePreviewParam;
    this.createdAt =
        lifecycle.createdAt() != null ? lifecycle.createdAt() : OffsetDateTime.now();
    this.purgedAt = lifecycle.purgedAt();
  }

  /** @param id identificador único del incidente
   * @param context mensaje, alumno y curso del incidente
   * @param details motivo y vista previa del bloqueo
   * @return el incidente de bloqueo creado */
  public static ModerationIncident ofBlock(
      UUID id, IncidentContext context, BlockDetails details) {
    return new ModerationIncident(
        id,
        context,
        "BLOCK",
        details.reasonCode(),
        details.preview(),
        new Lifecycle(OffsetDateTime.now(), null));
  }

  /** @return {@code true} si el incidente sigue en estado de bloqueo */
  public boolean isBlock() {
    return "BLOCK".equalsIgnoreCase(this.status);
  }

  /** @return {@code true} si ya fue resuelto (confirmado o revertido) */
  public boolean isResolved() {
    return "CONFIRMED".equalsIgnoreCase(this.status) || "REVERSED".equalsIgnoreCase(this.status);
  }

  /** @return {@code true} si el detalle del incidente ya fue purgado */
  public boolean isPurged() {
    return this.purgedAt != null;
  }

  /** Devuelve una copia del incidente con el detalle purgado (sin vista previa
   * del mensaje) y la fecha de purga en el momento actual.
   * @return el incidente purgado */
  public ModerationIncident purge() {
    return new ModerationIncident(
        this.id,
        new IncidentContext(this.messageId, this.userId, this.courseId),
        this.status,
        this.reasonCode,
        null,
        new Lifecycle(this.createdAt, OffsetDateTime.now()));
  }

  /** Copia el incidente con su estado actualizado a la resolución dada.
   * @param resolution nuevo estado ({@code CONFIRMED} o {@code REVERSED})
   * @return el incidente resuelto */
  public ModerationIncident resolve(String resolution) {
    return new ModerationIncident(
        this.id,
        new IncidentContext(this.messageId, this.userId, this.courseId),
        resolution,
        this.reasonCode,
        this.messagePreview,
        new Lifecycle(this.createdAt, this.purgedAt));
  }

  /** @param callerUserId id del usuario que hace el pedido
   * @return {@code true} si el incidente pertenece al usuario dado */
  public boolean isOwnedBy(String callerUserId) {
    return callerUserId != null && this.userId.equals(callerUserId.trim());
  }

  /** @return identificador único del incidente */
  public UUID getId() {
    return id;
  }

  /** @return id del mensaje moderado */
  public String getMessageId() {
    return messageId;
  }

  /** @return id del alumno autor del mensaje */
  public String getUserId() {
    return userId;
  }

  /** @return id de curso/cohorte al que pertenece el mensaje */
  public String getCourseId() {
    return courseId;
  }

  /** @return estado: {@code BLOCK}, {@code CONFIRMED} o {@code REVERSED} */
  public String getStatus() {
    return status;
  }

  /** @return código de motivo de la detección que originó el incidente */
  public String getReasonCode() {
    return reasonCode;
  }

  /** @return vista previa del mensaje, o {@code null} si fue purgada */
  public String getMessagePreview() {
    return messagePreview;
  }

  /** @return momento de creación del incidente */
  public OffsetDateTime getCreatedAt() {
    return createdAt;
  }

  /** @return momento de purga del detalle, o {@code null} si no fue purgado */
  public OffsetDateTime getPurgedAt() {
    return purgedAt;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof ModerationIncident that)) {
      return false;
    }
    return Objects.equals(id, that.id)
        && Objects.equals(messageId, that.messageId)
        && Objects.equals(userId, that.userId)
        && Objects.equals(courseId, that.courseId)
        && Objects.equals(status, that.status);
  }

  @Override
  public int hashCode() {
    return Objects.hash(id, messageId, userId, courseId, status);
  }
}
