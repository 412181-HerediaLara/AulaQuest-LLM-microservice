package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Resumen seguro de un incidente de moderación. */
public final class ModerationIncidentSummary {
  /** Maximum number of characters exposed in a message preview. */
  private static final int MAX_PREVIEW_LENGTH = 200;

  /** Identidad del incidente. */
  private final Identity identity;
  /** Preview seguro del mensaje. */
  private final String messagePreviewValue;
  /** Código de motivo. */
  private final String reasonCodeValue;
  /** Decisión efectiva. */
  private final String decisionValue;
  /** Datos de apelación. */
  private final Appeal appeal;
  /** Estado original del incidente. */
  private final String statusValue;

  private ModerationIncidentSummary(
      Identity identityParam,
      String messagePreview,
      String reasonCode,
      String decision,
      Appeal appealParam,
      String status) {
    this.identity = identityParam;
    this.messagePreviewValue = messagePreview;
    this.reasonCodeValue = reasonCode;
    this.decisionValue = decision;
    this.appeal = appealParam;
    this.statusValue = status;
  }

  /** @param incidentId identificador único del incidente
   * @param createdAt momento de creación del incidente
   * @param courseId id de curso/cohorte al que pertenece el mensaje */
  public record Identity(UUID incidentId, OffsetDateTime createdAt, String courseId) { }

  /** @param hasAppeal si el incidente tiene una apelación asociada
   * @param appealReason motivo de la apelación, si existe */
  public record Appeal(boolean hasAppeal, String appealReason) { }

  /** @param rawMessagePreview vista previa sin recortar
   * @param isPurged si el incidente fue purgado */
  public record PreviewSource(String rawMessagePreview, boolean isPurged) { }

  /** @param identity identidad del incidente
   * @param previewSource preview crudo y estado de purga
   * @param reasonCode código de motivo de la detección
   * @param status estado actual del incidente
   * @param appeal apelación asociada, si existe
   * @return el resumen construido con preview seguro */
  public static ModerationIncidentSummary of(
      Identity identity,
      PreviewSource previewSource,
      String reasonCode,
      String status,
      Appeal appeal) {
    String safePreview =
        toSafePreview(previewSource.isPurged(), previewSource.rawMessagePreview());
    String effectiveStatus = status != null ? status : "BLOCK";
    return new ModerationIncidentSummary(
        identity,
        safePreview,
        reasonCode,
        effectiveStatus,
        appeal,
        status);
  }

  /** @return identificador del incidente */
  public UUID incidentId() {
    return identity.incidentId();
  }

  /** @return preview seguro del mensaje */
  public String messagePreview() {
    return messagePreviewValue;
  }

  /** @return código de motivo */
  public String reasonCode() {
    return reasonCodeValue;
  }

  /** @return decisión efectiva */
  public String decision() {
    return decisionValue;
  }

  /** @return instante de creación */
  public OffsetDateTime createdAt() {
    return identity.createdAt();
  }

  /** @return si existe una apelación */
  public boolean hasAppeal() {
    return appeal.hasAppeal();
  }

  /** @return motivo de apelación */
  public String appealReason() {
    return appeal.appealReason();
  }

  /** @return curso o cohorte */
  public String courseId() {
    return identity.courseId();
  }

  /** @return estado original */
  public String status() {
    return statusValue;
  }

  private static String toSafePreview(boolean purged, String rawMessagePreview) {
    if (purged) {
      return "PURGED";
    }
    if (rawMessagePreview == null) {
      return null;
    }
    String trimmed = rawMessagePreview.trim();
    return trimmed.length() > MAX_PREVIEW_LENGTH
        ? trimmed.substring(0, MAX_PREVIEW_LENGTH)
        : trimmed;
  }
}
