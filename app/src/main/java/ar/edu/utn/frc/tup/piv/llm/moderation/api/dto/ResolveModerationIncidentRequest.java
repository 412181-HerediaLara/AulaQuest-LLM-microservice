package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;

/** Resuelve un incidente (CA3); acepta 'resolution_reason' o 'reason'.
 * @param resolution tipo de resolución a aplicar (CONFIRMED o REVERSED)
 * @param resolutionReason motivo de la resolución (campo preferido)
 * @param reason alias de compatibilidad de {@code resolutionReason} */
public record ResolveModerationIncidentRequest(
    @NotNull(message = "resolution es obligatorio") @JsonProperty("resolution") String resolution,
    @JsonProperty("resolution_reason") String resolutionReason,
    @JsonProperty("reason") String reason) {
  /** @return {@code resolutionReason} si viene informado, sino {@code reason} */
  public String effectiveReason() {
    if (resolutionReason != null && !resolutionReason.isBlank()) {
      return resolutionReason;
    }
    return reason;
  }
}
