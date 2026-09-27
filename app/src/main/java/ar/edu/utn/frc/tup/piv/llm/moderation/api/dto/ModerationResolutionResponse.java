package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

/** @param incidentId id del incidente resuelto
 * @param resolution tipo de resolución aplicada
 * @param resolvedBy id o rol de quien resolvió el incidente
 * @param resolutionReason motivo de la resolución
 * @param resolvedAt momento en que se aplicó la resolución
 * @param status estado resultante del incidente */
public record ModerationResolutionResponse(
    @JsonProperty("incident_id") UUID incidentId,
    @JsonProperty("resolution") String resolution,
    @JsonProperty("resolved_by") String resolvedBy,
    @JsonProperty("resolution_reason") String resolutionReason,
    @JsonProperty("resolved_at") OffsetDateTime resolvedAt,
    @JsonProperty("status") String status) { }
