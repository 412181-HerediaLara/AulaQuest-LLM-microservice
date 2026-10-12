package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Activación de una versión (POST /admin/moderation/policy/activations).
 * @param version versión que pasa a regir
 * @param expectedActiveVersion la que el ADMIN vio vigente; nula si regía el yml
 * @param reason motivo
 * @param exceptionReason motivo de la excepción si el examen no alcanzó, o nulo */
public record ModerationPolicyActivationRequest(
    @NotNull(message = "version is required") @Min(1) @JsonProperty("version") Integer version,
    @Min(1) @JsonProperty("expected_active_version") Integer expectedActiveVersion,
    @NotBlank(message = "reason is required")
        @Size(max = ModerationPolicyActivationRequest.MAX_REASON,
            message = "reason must be at most 500 characters")
        @JsonProperty("reason")
        String reason,
    @Size(max = ModerationPolicyActivationRequest.MAX_REASON,
            message = "exception_reason must be at most 500 characters")
        @JsonProperty("exception_reason")
        String exceptionReason) {

  /** Longitud máxima de los motivos. */
  static final int MAX_REASON = 500;
}
