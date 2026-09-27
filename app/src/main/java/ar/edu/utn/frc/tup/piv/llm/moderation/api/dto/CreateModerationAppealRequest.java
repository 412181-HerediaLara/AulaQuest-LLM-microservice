package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Payload de solicitud para POST /moderation/v1/appeals (LLM-S12-H01).
 *
 * @param incidentId id del incidente de moderación a apelar
 * @param appealReason motivo de la apelación, entre 20 y 1000 caracteres
 */
public record CreateModerationAppealRequest(
    @NotNull(message = "incident_id es obligatorio") @JsonProperty("incident_id") UUID incidentId,
    @NotBlank(message = "appeal_reason es obligatorio")
        @Size(
            min = CreateModerationAppealRequest.MIN_REASON_LENGTH,
            max = CreateModerationAppealRequest.MAX_REASON_LENGTH,
            message = "appeal_reason debe tener entre 20 y 1000 caracteres")
        @JsonProperty("appeal_reason")
        String appealReason) {
  /** Longitud mínima permitida para el motivo de apelación. */
  static final int MIN_REASON_LENGTH = 20;
  /** Longitud máxima permitida para el motivo de apelación. */
  static final int MAX_REASON_LENGTH = 1000;
}
