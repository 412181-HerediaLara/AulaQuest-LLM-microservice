package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** Completar las respuestas que faltan (POST .../responses/completions).
 * @param provider id del proveedor, como figura en el estado
 * @param dataset CALIBRATION, GOLDEN o ALL; nunca texto libre
 * @param confirmedCalls las llamadas que el ADMIN vio que faltaban */
public record ModerationPolicyCompletionRequest(
    @NotBlank(message = "provider is required") @JsonProperty("provider") String provider,
    @NotNull(message = "dataset is required")
        @Pattern(regexp = "CALIBRATION|GOLDEN|ALL",
            message = "dataset must be CALIBRATION, GOLDEN or ALL")
        @JsonProperty("dataset")
        String dataset,
    @NotNull(message = "confirmed_calls is required")
        @Min(value = 1, message = "confirmed_calls must be at least 1")
        @JsonProperty("confirmed_calls")
        Integer confirmedCalls) {
}
