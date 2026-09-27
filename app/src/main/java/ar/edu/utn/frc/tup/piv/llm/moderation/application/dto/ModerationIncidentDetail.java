package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationIncident;
import java.time.OffsetDateTime;
import java.util.UUID;

/** @param incidentId identificador único del incidente
 * @param context mensaje, alumno y curso del incidente
 * @param classification estado y motivo de detección del incidente
 * @param content texto del mensaje y su ciclo de vida (creación/purga)
 * @param resolution resolución aplicada, o {@code null} si no fue resuelto
 * @param appeal apelación asociada al incidente, si existe */
public record ModerationIncidentDetail(
    UUID incidentId,
    ModerationIncident.IncidentContext context,
    Classification classification,
    Content content,
    String resolution,
    Appeal appeal) {

  /** @param status estado del incidente
   * @param reasonCode código de motivo de la detección que lo originó */
  public record Classification(String status, String reasonCode) { }

  /** @param text texto del mensaje, o {@code "PURGED"} si fue purgado
   * @param createdAt momento de creación del incidente
   * @param purgedAt momento de purga, o {@code null} si no fue purgado */
  public record Content(String text, OffsetDateTime createdAt, OffsetDateTime purgedAt) { }

  /** @param hasAppeal si el incidente tiene una apelación asociada
   * @param appealReason motivo de la apelación, si existe */
  public record Appeal(boolean hasAppeal, String appealReason) { }
}
