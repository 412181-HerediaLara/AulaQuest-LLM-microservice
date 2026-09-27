package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/** @param incidentId id del incidente resuelto
 * @param resolution tipo de resolución aplicada
 * @param resolvedBy id o rol de quien resolvió el incidente
 * @param resolutionReason motivo de la resolución
 * @param resolvedAt momento en que se aplicó la resolución
 * @param status estado resultante del incidente */
public record ModerationResolutionResult(
    UUID incidentId,
    String resolution,
    String resolvedBy,
    String resolutionReason,
    OffsetDateTime resolvedAt,
    String status) { }
